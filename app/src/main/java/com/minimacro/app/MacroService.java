package com.minimacro.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Coração do app. Como serviço de acessibilidade ele consegue:
 *  - desenhar o painel flutuante por cima de qualquer app (sem pedir a permissão
 *    "sobrepor a outros apps");
 *  - injetar toques na tela (dispatchGesture) para reproduzir o macro.
 *
 * Gravação: o Android não deixa um app "espiar" toques feitos em outro app. Por isso,
 * enquanto grava, uma camada transparente em tela cheia recebe o toque, guarda o
 * caminho e, assim que o dedo solta, repete o mesmo gesto no app de baixo.
 */
public class MacroService extends AccessibilityService {

    private enum State { IDLE, RECORDING, PLAYING }

    private static final float[] SPEEDS = {0.5f, 1f, 2f, 4f, 8f};
    private static final String[] SPEED_LABELS = {"0,5x", "1x", "2x", "4x", "8x"};
    private static final int MAX_POINTS = 4000;
    private static final int MAX_LOOPS = 9999;
    /** Tempo para a camada de gravação "sair da frente" antes de repassar o toque. */
    private static final long PASS_DELAY_MS = 60;
    /** Toques injetados pelo sistema chegam com este id de dispositivo. */
    private static final int INJECTED_DEVICE_ID = -1;

    private static final int WHITE = 0xFFE8EAED;
    private static final int GREY = 0xFF9AA0A6;
    private static final int RED = 0xFFFF5252;
    private static final int GREEN = 0xFF69F0AE;
    private static final int BLUE = 0xFF8AB4F8;

    static MacroService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private MacroStore store;
    private SharedPreferences prefs;

    private State state = State.IDLE;
    private Macro current;
    /** 0 = repetir para sempre. */
    private int loops = 1;
    private int speedIdx = 1;

    // ---- painel flutuante ----
    private LinearLayout panel;
    private WindowManager.LayoutParams panelLp;
    private boolean panelShown;
    private boolean collapsed;
    private boolean optsOpen;
    private boolean filesOpen;
    private TextView btnRec, btnPlay, btnStop, btnOpts, btnFiles, btnClose;
    private TextView status, loopsView, speedView;
    private LinearLayout optsBox, filesBox, filesList;
    private ScrollView filesScroll;

    // ---- gravação ----
    private View capture;
    private WindowManager.LayoutParams captureLp;
    private long recStart;
    private long gestureStart;
    private boolean passing;
    private final SparseArray<Track> tracks = new SparseArray<>();
    private final List<Track> finished = new ArrayList<>();

    // ---- reprodução ----
    private int loopIndex;
    private int eventIndex;
    private long loopStart;
    private boolean gestureBusy;
    private long busyDeadline;
    /** true quando os toques de verdade chegam com o mesmo id dos toques injetados (emuladores). */
    private boolean virtualIdIsReal;
    /** true depois que um mouse passou por cima do painel ou da camada de gravação. */
    private boolean mouseSeen;
    private int passTries;

    // ---- cursor desenhado pelo app ----
    private final Paint cursorFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cursorEdge = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Caminho de um dedo enquanto ele está na tela. */
    private static final class Track {
        long start;
        long end;
        float[] xs = new float[16];
        float[] ys = new float[16];
        int n;

        void add(float x, float y) {
            if (n >= MAX_POINTS) {
                // gesto longo demais: mantém o último ponto atualizado
                xs[n - 1] = x;
                ys[n - 1] = y;
                return;
            }
            if (n == xs.length) {
                xs = Arrays.copyOf(xs, n * 2);
                ys = Arrays.copyOf(ys, n * 2);
            }
            xs[n] = x;
            ys[n] = y;
            n++;
        }
    }

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        store = new MacroStore(this);
        prefs = getSharedPreferences("minimacro", Context.MODE_PRIVATE);
        loops = clamp(prefs.getInt("loops", 1), 0, MAX_LOOPS);
        speedIdx = clamp(prefs.getInt("speed", 1), 0, SPEEDS.length - 1);
        if (panel == null) {
            buildPanel();
        }
        showPanel();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Não usamos eventos de acessibilidade: o serviço só desenha o painel e injeta toques.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        teardown();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        teardown();
        super.onDestroy();
    }

    private void teardown() {
        handler.removeCallbacksAndMessages(null);
        state = State.IDLE;
        removeCapture();
        if (panelShown && panel != null) {
            try {
                wm.removeViewImmediate(panel);
            } catch (RuntimeException ignored) {
            }
        }
        panelShown = false;
        if (instance == this) {
            instance = null;
        }
    }

    // ------------------------------------------------------------------
    // Painel
    // ------------------------------------------------------------------

    /**
     * Painel flutuante. Duas coisas além de um LinearLayout comum:
     *  - ignora os toques que o próprio macro injeta, para ele não apertar "parar" sozinho;
     *  - desenha um cursor quando o mouse passa por cima (em emuladores o cursor do jogo
     *    some em cima do painel, e sem isso não dá para ver onde o mouse está).
     */
    private final class PanelLayout extends LinearLayout {
        private float hoverX;
        private float hoverY;
        private boolean hovering;

        PanelLayout(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent e) {
            boolean virtual = e.getDeviceId() == INJECTED_DEVICE_ID;
            if (virtual && state != State.PLAYING && !passing) {
                // Neste aparelho (emulador) os toques de verdade também chegam com esse id,
                // então ele não serve para separar o que é do macro.
                virtualIdIsReal = true;
            }
            if (virtual && state == State.PLAYING && gestureBusy && !virtualIdIsReal) {
                return true;
            }
            return super.dispatchTouchEvent(e);
        }

        @Override
        public boolean onInterceptHoverEvent(MotionEvent e) {
            mouseSeen = true;
            hovering = e.getActionMasked() != MotionEvent.ACTION_HOVER_EXIT;
            hoverX = e.getX();
            hoverY = e.getY();
            invalidate();
            return false;
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (hovering) {
                drawCursor(canvas, hoverX, hoverY, false);
            }
        }
    }

    /** Bolinha que marca onde o mouse (ou o dedo) está. */
    private void drawCursor(Canvas canvas, float x, float y, boolean pressed) {
        float radius = dp(pressed ? 9 : 6);
        cursorFill.setStyle(Paint.Style.FILL);
        cursorFill.setColor(pressed ? 0xDDFF5252 : 0xFFFFFFFF);
        cursorEdge.setStyle(Paint.Style.STROKE);
        cursorEdge.setStrokeWidth(dp(2));
        cursorEdge.setColor(0xFF000000);
        canvas.drawCircle(x, y, radius, cursorFill);
        canvas.drawCircle(x, y, radius, cursorEdge);
    }

    private void useArrowPointer(View view) {
        try {
            view.setPointerIcon(PointerIcon.getSystemIcon(this, PointerIcon.TYPE_ARROW));
        } catch (RuntimeException ignored) {
        }
    }

    private void buildPanel() {
        panel = new PanelLayout(this);
        useArrowPointer(panel);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(box(0xF01E1F22, dp(14), 0x40FFFFFF));
        int pad = dp(6);
        panel.setPadding(pad, pad, pad, pad);

        // linha principal de botões
        LinearLayout bar = row();
        TextView handle = button("⋮⋮", GREY, null);
        handle.setOnTouchListener(new DragListener());
        btnRec = button("●", RED, v -> startRecording());
        btnPlay = button("▶︎", GREEN, v -> startPlayback());
        btnStop = button("■", WHITE, v -> stopAll());
        btnOpts = button("⚙︎", WHITE, v -> {
            optsOpen = !optsOpen;
            filesOpen = false;
            updateUi();
        });
        btnFiles = button("≡", WHITE, v -> {
            filesOpen = !filesOpen;
            optsOpen = false;
            if (filesOpen) {
                refreshFiles();
            }
            updateUi();
        });
        btnClose = button("×", GREY, v -> hidePanel());
        bar.addView(handle);
        bar.addView(btnRec);
        bar.addView(btnPlay);
        bar.addView(btnStop);
        bar.addView(btnOpts);
        bar.addView(btnFiles);
        bar.addView(btnClose);
        panel.addView(bar);

        status = label("", 11, GREY);
        status.setPadding(dp(6), dp(2), dp(6), dp(2));
        panel.addView(status);

        // opções: repetições e velocidade
        optsBox = new LinearLayout(this);
        optsBox.setOrientation(LinearLayout.VERTICAL);
        optsBox.setPadding(dp(6), dp(4), dp(6), dp(2));

        LinearLayout r1 = row();
        r1.addView(label("Repetir", 13, WHITE));
        TextView minus = button("−", WHITE, v -> changeLoops(-1));
        minus.setOnLongClickListener(v -> {
            changeLoops(-10);
            return true;
        });
        TextView plus = button("+", WHITE, v -> changeLoops(1));
        plus.setOnLongClickListener(v -> {
            changeLoops(10);
            return true;
        });
        loopsView = label("", 15, WHITE);
        loopsView.setMinWidth(dp(48));
        loopsView.setGravity(Gravity.CENTER);
        r1.addView(minus);
        r1.addView(loopsView);
        r1.addView(plus);
        r1.addView(button("∞", BLUE, v -> setLoops(0)));
        optsBox.addView(r1);

        LinearLayout r2 = row();
        r2.addView(label("Velocidade", 13, WHITE));
        speedView = button("1x", BLUE, v -> cycleSpeed());
        speedView.setMinWidth(dp(64));
        r2.addView(speedView);
        optsBox.addView(r2);

        TextView hint = label("Segure − / + para pular de 10 em 10", 10, GREY);
        optsBox.addView(hint);
        panel.addView(optsBox);

        // arquivos: salvar e abrir
        filesBox = new LinearLayout(this);
        filesBox.setOrientation(LinearLayout.VERTICAL);
        filesBox.setPadding(dp(6), dp(4), dp(6), dp(2));
        TextView save = label("Salvar macro atual", 14, GREEN);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        save.setPadding(dp(8), dp(8), dp(8), dp(8));
        save.setBackground(box(0x22FFFFFF, dp(8), 0));
        save.setOnClickListener(v -> saveCurrent());
        filesBox.addView(save, new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView openTitle = label("Abrir:", 11, GREY);
        openTitle.setPadding(dp(2), dp(6), 0, dp(2));
        filesBox.addView(openTitle);
        filesList = new LinearLayout(this);
        filesList.setOrientation(LinearLayout.VERTICAL);
        filesScroll = new ScrollView(this);
        filesScroll.addView(filesList);
        filesBox.addView(filesScroll, new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(filesBox);

        panelLp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        panelLp.gravity = Gravity.TOP | Gravity.START;
        panelLp.x = dp(12);
        panelLp.y = dp(96);

        updateUi();
    }

    /** Mostra o painel (chamado também pela tela principal do app). */
    void showPanel() {
        if (panel == null || panelShown) {
            return;
        }
        try {
            wm.addView(panel, panelLp);
            panelShown = true;
        } catch (RuntimeException e) {
            toast("Não consegui mostrar o painel");
        }
    }

    boolean isPanelShown() {
        return panelShown;
    }

    private void hidePanel() {
        if (state != State.IDLE || !panelShown) {
            return;
        }
        try {
            wm.removeViewImmediate(panel);
        } catch (RuntimeException ignored) {
        }
        panelShown = false;
        toast("Painel escondido. Abra o MiniMacro para mostrar de novo.");
    }

    /** Recoloca o painel por cima da camada de gravação. */
    private void raisePanel() {
        if (!panelShown) {
            return;
        }
        try {
            wm.removeViewImmediate(panel);
            wm.addView(panel, panelLp);
        } catch (RuntimeException ignored) {
        }
    }

    private void updateUi() {
        if (panel == null) {
            return;
        }
        boolean idle = state == State.IDLE;
        boolean open = !collapsed;
        btnRec.setVisibility(vis(idle && open));
        btnPlay.setVisibility(vis(idle && open));
        btnOpts.setVisibility(vis(idle && open));
        btnFiles.setVisibility(vis(idle && open));
        btnClose.setVisibility(vis(idle && open));
        btnStop.setVisibility(vis(!idle));
        status.setVisibility(vis(open || !idle));
        optsBox.setVisibility(vis(idle && open && optsOpen));
        filesBox.setVisibility(vis(idle && open && filesOpen));

        status.setText(describe());
        status.setTextColor(state == State.RECORDING ? RED : state == State.PLAYING ? GREEN : GREY);
        loopsView.setText(loops == 0 ? "∞" : String.valueOf(loops));
        speedView.setText(SPEED_LABELS[speedIdx]);
    }

    private String describe() {
        if (state == State.RECORDING) {
            return "Gravando… " + current.events.size() + " toques";
        }
        if (state == State.PLAYING) {
            return "Reproduzindo " + loopIndex + "/" + (loops == 0 ? "∞" : String.valueOf(loops));
        }
        if (current == null || current.events.isEmpty()) {
            return "Sem macro · toque em ● para gravar";
        }
        String n = current.name.isEmpty() ? "Não salvo" : current.name;
        return n + " · " + current.events.size() + " toques · "
                + String.format(Locale.US, "%.1fs", current.totalLength() / 1000f);
    }

    private void changeLoops(int delta) {
        if (loops == 0) {
            setLoops(1);
        } else {
            setLoops(clamp(loops + delta, 1, MAX_LOOPS));
        }
    }

    private void setLoops(int value) {
        loops = value;
        prefs.edit().putInt("loops", loops).apply();
        updateUi();
    }

    private void cycleSpeed() {
        speedIdx = (speedIdx + 1) % SPEEDS.length;
        prefs.edit().putInt("speed", speedIdx).apply();
        updateUi();
    }

    private void refreshFiles() {
        filesList.removeAllViews();
        List<String> names = store.list();
        if (names.isEmpty()) {
            TextView none = label("Nenhum macro salvo ainda", 12, GREY);
            none.setPadding(dp(4), dp(6), dp(4), dp(6));
            filesList.addView(none);
        }
        for (final String name : names) {
            TextView item = label(name, 14, WHITE);
            item.setPadding(dp(8), dp(9), dp(8), dp(9));
            item.setOnClickListener(v -> loadMacro(name));
            filesList.addView(item);
        }
        ViewGroup.LayoutParams lp = filesScroll.getLayoutParams();
        lp.height = names.size() > 4 ? dp(160) : ViewGroup.LayoutParams.WRAP_CONTENT;
        filesScroll.setLayoutParams(lp);
    }

    private void saveCurrent() {
        if (current == null || current.events.isEmpty()) {
            toast("Grave um macro antes de salvar");
            return;
        }
        if (current.name.isEmpty()) {
            current.name = store.nextAutoName();
        }
        try {
            store.save(current);
            toast("Salvo: " + current.name);
        } catch (Exception e) {
            toast("Erro ao salvar");
        }
        refreshFiles();
        updateUi();
    }

    private void loadMacro(String name) {
        try {
            current = store.load(name);
            filesOpen = false;
            toast("Aberto: " + name);
        } catch (Exception e) {
            toast("Não consegui abrir esse macro");
        }
        updateUi();
    }

    /** Arrastar move o painel; um toque simples recolhe/expande. */
    private final class DragListener implements View.OnTouchListener {
        private float downX;
        private float downY;
        private int startX;
        private int startY;
        private boolean moved;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = panelLp.x;
                    startY = panelLp.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    int slop = ViewConfiguration.get(MacroService.this).getScaledTouchSlop();
                    if (!moved && Math.hypot(dx, dy) > slop) {
                        moved = true;
                    }
                    if (moved && panelShown) {
                        panelLp.x = Math.max(0, startX + (int) dx);
                        panelLp.y = Math.max(0, startY + (int) dy);
                        try {
                            wm.updateViewLayout(panel, panelLp);
                        } catch (RuntimeException ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!moved) {
                        collapsed = !collapsed;
                        updateUi();
                    }
                    return true;
                default:
                    return true;
            }
        }
    }

    // ------------------------------------------------------------------
    // Gravação
    // ------------------------------------------------------------------

    /**
     * Camada transparente em tela cheia que recebe os toques durante a gravação.
     * Como ela fica na frente do jogo, o jogo deixa de ver o mouse; por isso a camada
     * desenha o próprio cursor, que acompanha o mouse e fica vermelho ao clicar.
     */
    private final class CaptureView extends View {
        private float cursorX;
        private float cursorY;
        private boolean hasCursor;
        private boolean pressed;

        CaptureView(Context c) {
            super(c);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            track(e, action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL);
            onCaptureTouch(e);
            return true;
        }

        @Override
        public boolean onHoverEvent(MotionEvent e) {
            mouseSeen = true;
            track(e, false);
            return true;
        }

        private void track(MotionEvent e, boolean down) {
            cursorX = e.getX();
            cursorY = e.getY();
            hasCursor = true;
            pressed = down;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (hasCursor) {
                drawCursor(canvas, cursorX, cursorY, pressed);
            }
        }
    }

    private void startRecording() {
        if (state != State.IDLE) {
            return;
        }
        optsOpen = false;
        filesOpen = false;
        tracks.clear();
        finished.clear();
        passing = false;

        CaptureView view = new CaptureView(this);
        useArrowPointer(view);
        view.setBackground(box(0x00000000, 0, 0x99FF5252)); // borda vermelha = gravando
        captureLp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        captureLp.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= 28) {
            captureLp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        try {
            wm.addView(view, captureLp);
        } catch (RuntimeException e) {
            toast("Não consegui iniciar a gravação");
            return;
        }
        capture = view;
        raisePanel();

        current = new Macro();
        recStart = SystemClock.uptimeMillis();
        state = State.RECORDING;
        updateUi();
    }

    private void stopRecording() {
        if (state != State.RECORDING) {
            return;
        }
        current.duration = SystemClock.uptimeMillis() - recStart;
        handler.removeCallbacks(passStart);
        handler.removeCallbacks(passTimeout);
        passing = false;
        removeCapture();
        state = State.IDLE;
        updateUi();
        if (current.events.isEmpty()) {
            toast("Nenhum toque gravado");
        }
    }

    private void removeCapture() {
        if (capture != null) {
            try {
                wm.removeViewImmediate(capture);
            } catch (RuntimeException ignored) {
            }
            capture = null;
        }
    }

    private void setCaptureTouchable(boolean touchable) {
        if (capture == null) {
            return;
        }
        if (touchable) {
            captureLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            captureLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        try {
            wm.updateViewLayout(capture, captureLp);
        } catch (RuntimeException ignored) {
        }
    }

    private void onCaptureTouch(MotionEvent e) {
        // "passing" já cobre o toque que nós mesmos repassamos ao jogo; não dá para filtrar
        // pelo id do dispositivo porque em emuladores o toque de verdade usa o mesmo id.
        if (state != State.RECORDING || passing) {
            return;
        }
        // getX/getY são relativos à camada; somando a diferença viram coordenadas de tela.
        float offX = e.getRawX() - e.getX();
        float offY = e.getRawY() - e.getY();
        long now = e.getEventTime();
        int action = e.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            tracks.clear();
            finished.clear();
            gestureStart = now;
            beginTrack(e, 0, now, offX, offY);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            beginTrack(e, e.getActionIndex(), now, offX, offY);
        } else if (action == MotionEvent.ACTION_MOVE) {
            for (int i = 0; i < e.getPointerCount(); i++) {
                Track t = tracks.get(e.getPointerId(i));
                if (t != null) {
                    t.add(e.getX(i) + offX, e.getY(i) + offY);
                }
            }
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            endTrack(e, e.getActionIndex(), now, offX, offY);
        } else if (action == MotionEvent.ACTION_UP) {
            endTrack(e, e.getActionIndex(), now, offX, offY);
            commitGesture();
        } else if (action == MotionEvent.ACTION_CANCEL) {
            for (int i = 0; i < tracks.size(); i++) {
                Track t = tracks.valueAt(i);
                t.end = now;
                finished.add(t);
            }
            tracks.clear();
            commitGesture();
        }
    }

    private void beginTrack(MotionEvent e, int index, long now, float offX, float offY) {
        Track t = new Track();
        t.start = now;
        t.add(e.getX(index) + offX, e.getY(index) + offY);
        tracks.put(e.getPointerId(index), t);
    }

    private void endTrack(MotionEvent e, int index, long now, float offX, float offY) {
        int id = e.getPointerId(index);
        Track t = tracks.get(id);
        if (t == null) {
            return;
        }
        t.add(e.getX(index) + offX, e.getY(index) + offY);
        t.end = now;
        tracks.remove(id);
        finished.add(t);
    }

    private void commitGesture() {
        Macro.Event ev = new Macro.Event();
        ev.at = Math.max(0, gestureStart - recStart);
        long maxDur = GestureDescription.getMaxGestureDuration();
        int maxStrokes = GestureDescription.getMaxStrokeCount();
        for (Track t : finished) {
            if (t.n == 0 || ev.strokes.size() >= maxStrokes) {
                continue;
            }
            Macro.Stroke s = new Macro.Stroke();
            s.start = Math.min(Math.max(0, t.start - gestureStart), maxDur - 1);
            s.duration = Math.max(1, Math.min(t.end - t.start, maxDur - s.start));
            s.xs = Arrays.copyOf(t.xs, t.n);
            s.ys = Arrays.copyOf(t.ys, t.n);
            ev.strokes.add(s);
        }
        finished.clear();
        tracks.clear();
        if (ev.strokes.isEmpty()) {
            return;
        }
        current.events.add(ev);
        updateUi();
        passThrough(ev);
    }

    // Repassa o gesto recém-gravado para o app que está embaixo.
    private Macro.Event passEvent;

    private final Runnable passStart = new Runnable() {
        @Override
        public void run() {
            if (state != State.RECORDING || passEvent == null) {
                endPassThrough();
                return;
            }
            // Com mouse, qualquer movimento do cursor pode cancelar um toque injetado que
            // ainda está em andamento. Um toque bem curto quase não dá tempo de ser cancelado.
            Macro.Event toSend = mouseSeen ? quickTap(passEvent) : passEvent;
            boolean ok = dispatch(toSend, 1f, passCallback);
            if (ok) {
                handler.postDelayed(passTimeout, toSend.length() + 1500);
            } else {
                endPassThrough();
            }
        }
    };

    private final Runnable passTimeout = new Runnable() {
        @Override
        public void run() {
            endPassThrough();
        }
    };

    private final GestureResultCallback passCallback = new GestureResultCallback() {
        @Override
        public void onCompleted(GestureDescription g) {
            endPassThrough();
        }

        @Override
        public void onCancelled(GestureDescription g) {
            // com mouse, tenta de novo algumas vezes: o cursor em movimento cancela o toque
            if (mouseSeen && state == State.RECORDING && passEvent != null && passTries < 3) {
                passTries++;
                handler.removeCallbacks(passTimeout);
                handler.postDelayed(passStart, 50);
            } else {
                endPassThrough();
            }
        }
    };

    /** Versão curtinha de um toque simples (um dedo, sem arrastar). Arrastos ficam como estão. */
    private Macro.Event quickTap(Macro.Event ev) {
        if (ev.strokes.size() != 1) {
            return ev;
        }
        Macro.Stroke s = ev.strokes.get(0);
        float slop = ViewConfiguration.get(this).getScaledTouchSlop();
        for (int i = 1; i < s.xs.length; i++) {
            if (Math.abs(s.xs[i] - s.xs[0]) > slop || Math.abs(s.ys[i] - s.ys[0]) > slop) {
                return ev;
            }
        }
        Macro.Stroke tap = new Macro.Stroke();
        tap.start = 0;
        tap.duration = Math.min(s.duration, 12);
        tap.xs = new float[] {s.xs[0]};
        tap.ys = new float[] {s.ys[0]};
        Macro.Event quick = new Macro.Event();
        quick.at = ev.at;
        quick.strokes.add(tap);
        return quick;
    }

    private void passThrough(Macro.Event ev) {
        passing = true;
        passTries = 0;
        passEvent = ev;
        setCaptureTouchable(false);
        handler.postDelayed(passStart, PASS_DELAY_MS);
    }

    private void endPassThrough() {
        handler.removeCallbacks(passTimeout);
        passEvent = null;
        if (!passing) {
            return;
        }
        passing = false;
        if (state == State.RECORDING) {
            setCaptureTouchable(true);
        }
    }

    // ------------------------------------------------------------------
    // Reprodução
    // ------------------------------------------------------------------

    private void startPlayback() {
        if (state != State.IDLE) {
            return;
        }
        if (current == null || current.events.isEmpty()) {
            toast("Grave ou abra um macro primeiro");
            return;
        }
        optsOpen = false;
        filesOpen = false;
        removeCapture();
        state = State.PLAYING;
        loopIndex = 0;
        gestureBusy = false;
        setKeepScreenOn(true);
        beginLoop();
    }

    private void stopPlayback() {
        if (state != State.PLAYING) {
            return;
        }
        handler.removeCallbacks(playStep);
        handler.removeCallbacks(loopEnd);
        state = State.IDLE;
        gestureBusy = false;
        setKeepScreenOn(false);
        updateUi();
    }

    private void stopAll() {
        if (state == State.RECORDING) {
            stopRecording();
        } else if (state == State.PLAYING) {
            stopPlayback();
        }
    }

    private void beginLoop() {
        loopIndex++;
        eventIndex = 0;
        loopStart = SystemClock.uptimeMillis();
        updateUi();
        scheduleNext();
    }

    private void scheduleNext() {
        float speed = SPEEDS[speedIdx];
        if (eventIndex < current.events.size()) {
            long at = current.events.get(eventIndex).at;
            handler.postAtTime(playStep, loopStart + (long) (at / speed));
        } else {
            long total = Math.max(20, (long) (current.totalLength() / speed));
            handler.postAtTime(loopEnd, loopStart + total);
        }
    }

    private final Runnable playStep = new Runnable() {
        @Override
        public void run() {
            if (state != State.PLAYING) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (gestureBusy && now < busyDeadline) {
                // o gesto anterior ainda não terminou: disparar outro agora cancelaria ele
                handler.postDelayed(this, 4);
                return;
            }
            Macro.Event ev = current.events.get(eventIndex++);
            float speed = SPEEDS[speedIdx];
            gestureBusy = dispatch(ev, speed, playCallback);
            busyDeadline = now + (long) (ev.length() / speed) + 1500;
            scheduleNext();
        }
    };

    private final Runnable loopEnd = new Runnable() {
        @Override
        public void run() {
            if (state != State.PLAYING) {
                return;
            }
            if (gestureBusy && SystemClock.uptimeMillis() < busyDeadline) {
                handler.postDelayed(this, 4);
                return;
            }
            if (loops != 0 && loopIndex >= loops) {
                stopPlayback();
            } else {
                beginLoop();
            }
        }
    };

    private final GestureResultCallback playCallback = new GestureResultCallback() {
        @Override
        public void onCompleted(GestureDescription g) {
            gestureBusy = false;
        }

        @Override
        public void onCancelled(GestureDescription g) {
            gestureBusy = false;
        }
    };

    /** Injeta um gesto na tela. Retorna false se o sistema recusou. */
    private boolean dispatch(Macro.Event ev, float speed, GestureResultCallback callback) {
        try {
            GestureDescription.Builder builder = new GestureDescription.Builder();
            int max = GestureDescription.getMaxStrokeCount();
            int count = 0;
            for (Macro.Stroke s : ev.strokes) {
                if (count >= max || s.xs.length == 0) {
                    continue;
                }
                Path path = new Path();
                path.moveTo(Math.max(0f, s.xs[0]), Math.max(0f, s.ys[0]));
                for (int i = 1; i < s.xs.length; i++) {
                    path.lineTo(Math.max(0f, s.xs[i]), Math.max(0f, s.ys[i]));
                }
                long start = (long) (s.start / speed);
                long duration = Math.max(10, (long) (s.duration / speed));
                builder.addStroke(new GestureDescription.StrokeDescription(path, start, duration));
                count++;
            }
            if (count == 0) {
                return false;
            }
            return dispatchGesture(builder.build(), callback, null);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void setKeepScreenOn(boolean on) {
        if (panelLp == null) {
            return;
        }
        if (on) {
            panelLp.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        } else {
            panelLp.flags &= ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        }
        if (panelShown) {
            try {
                wm.updateViewLayout(panel, panelLp);
            } catch (RuntimeException ignored) {
            }
        }
    }

    // ------------------------------------------------------------------
    // Utilitários de interface
    // ------------------------------------------------------------------

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private TextView label(String text, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView button(String text, int color, View.OnClickListener onClick) {
        TextView b = label(text, 20, color);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(dp(42));
        b.setMinHeight(dp(42));
        b.setPadding(dp(6), 0, dp(6), 0);
        if (onClick != null) {
            b.setOnClickListener(onClick);
        }
        // com mouse: o botão acende quando o cursor está em cima
        b.setOnHoverListener((v, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_HOVER_ENTER) {
                v.setBackground(box(0x33FFFFFF, dp(8), 0));
            } else if (action == MotionEvent.ACTION_HOVER_EXIT) {
                v.setBackground(null);
            }
            return false;
        });
        return b;
    }

    private GradientDrawable box(int fill, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (stroke != 0) {
            d.setStroke(dp(1), stroke);
        }
        return d;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static int vis(boolean visible) {
        return visible ? View.VISIBLE : View.GONE;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}

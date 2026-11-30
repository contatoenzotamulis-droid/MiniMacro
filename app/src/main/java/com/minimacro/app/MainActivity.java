package com.minimacro.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Tela inicial: ativa o serviço, mostra o painel e gerencia os macros salvos. */
public class MainActivity extends Activity {

    private static final int WHITE = 0xFFE8EAED;
    private static final int GREY = 0xFF9AA0A6;
    private static final int RED = 0xFFFF5252;
    private static final int GREEN = 0xFF69F0AE;
    private static final int BLUE = 0xFF8AB4F8;

    private MacroStore store;
    private TextView statusView;
    private LinearLayout listBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new MacroStore(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = text("MiniMacro", 28, WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("Grave seus toques e repita em qualquer app.", 14, GREY));

        statusView = text("", 15, WHITE);
        statusView.setPadding(dp(14), dp(12), dp(14), dp(12));
        statusView.setBackground(box(0xFF1E1F22));
        root.addView(statusView, margins(16));

        root.addView(bigButton("Ativar em Acessibilidade", BLUE, v -> openAccessibility()), margins(12));
        root.addView(bigButton("Mostrar painel flutuante", GREEN, v -> showPanel()), margins(8));

        TextView how = text(
                "Como usar\n"
                        + "1. Toque em \"Ativar em Acessibilidade\" e ligue o MiniMacro.\n"
                        + "    Se a opção estiver bloqueada: Configurações > Apps > MiniMacro > "
                        + "menu ⋮ > Permitir configurações restritas.\n"
                        + "2. Abra o jogo ou app. O painel fica por cima:\n"
                        + "    ● grava   ■ para   ▶︎ reproduz\n"
                        + "    ⚙︎ repetições (∞ = sem fim) e velocidade\n"
                        + "    ≡ salvar e abrir macros\n"
                        + "    ⋮⋮ arraste para mover, toque para recolher\n"
                        + "3. Ao gravar, cada toque chega ao jogo logo depois que você solta o dedo. "
                        + "Toque com calma: toques muito rápidos em sequência podem se perder. "
                        + "Para acelerar, use a velocidade na reprodução.",
                13, GREY);
        how.setLineSpacing(dp(3), 1f);
        root.addView(how, margins(20));

        TextView saved = text("Macros salvos", 18, WHITE);
        saved.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(saved, margins(24));

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox, margins(8));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF121316);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean on = MacroService.instance != null;
        statusView.setText(on
                ? "Serviço ativo ✓"
                : "Serviço desligado — ative em Acessibilidade para usar");
        statusView.setTextColor(on ? GREEN : RED);

        listBox.removeAllViews();
        List<String> names = store.list();
        if (names.isEmpty()) {
            listBox.addView(text("Nenhum ainda. Grave um macro e toque em ≡ > Salvar.", 13, GREY));
            return;
        }
        for (final String name : names) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(6), dp(6), dp(6));
            row.setBackground(box(0xFF1E1F22));

            TextView label = text(name, 15, WHITE);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(smallButton("Renomear", BLUE, v -> askRename(name)));
            row.addView(smallButton("Excluir", RED, v -> askDelete(name)));
            listBox.addView(row, margins(6));
        }
    }

    private void openAccessibility() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (RuntimeException e) {
            toast("Abra Configurações > Acessibilidade manualmente");
        }
    }

    private void showPanel() {
        MacroService service = MacroService.instance;
        if (service == null) {
            toast("Ative o MiniMacro em Acessibilidade primeiro");
            return;
        }
        service.showPanel();
        toast(service.isPanelShown() ? "Painel na tela. Agora abra o jogo." : "Não consegui mostrar o painel");
    }

    private void askRename(final String name) {
        final EditText input = new EditText(this);
        input.setText(name);
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("Renomear macro")
                .setView(input)
                .setPositiveButton("Salvar", (dialog, which) -> {
                    String target = MacroStore.clean(input.getText().toString());
                    if (target.isEmpty() || target.equals(name)) {
                        return;
                    }
                    if (!store.rename(name, target)) {
                        toast("Já existe um macro com esse nome");
                    }
                    refresh();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void askDelete(final String name) {
        new AlertDialog.Builder(this)
                .setTitle("Excluir \"" + name + "\"?")
                .setPositiveButton("Excluir", (dialog, which) -> {
                    store.delete(name);
                    refresh();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ---- utilitários de interface ----

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView bigButton(String s, int color, View.OnClickListener onClick) {
        TextView b = text(s, 16, 0xFF121316);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setBackground(box(color));
        b.setOnClickListener(onClick);
        return b;
    }

    private TextView smallButton(String s, int color, View.OnClickListener onClick) {
        TextView b = text(s, 13, color);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        b.setOnClickListener(onClick);
        return b;
    }

    private GradientDrawable box(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(12));
        return d;
    }

    private LinearLayout.LayoutParams margins(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}

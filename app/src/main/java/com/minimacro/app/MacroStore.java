package com.minimacro.app;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Guarda os macros como arquivos .json na pasta privada do app. */
public final class MacroStore {

    private static final String EXT = ".json";

    private final File dir;

    public MacroStore(Context context) {
        dir = new File(context.getFilesDir(), "macros");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
    }

    /** Nomes dos macros salvos, do mais recente para o mais antigo. */
    public List<String> list() {
        List<String> names = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) {
            return names;
        }
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : files) {
            String n = f.getName();
            if (f.isFile() && n.endsWith(EXT)) {
                names.add(n.substring(0, n.length() - EXT.length()));
            }
        }
        return names;
    }

    public boolean exists(String name) {
        return file(name).exists();
    }

    public void save(Macro macro) throws IOException, JSONException {
        byte[] data = macro.toJson().toString().getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(file(macro.name))) {
            out.write(data);
        }
    }

    public Macro load(String name) throws IOException, JSONException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(file(name))) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) {
                buf.write(chunk, 0, n);
            }
        }
        String text = new String(buf.toByteArray(), StandardCharsets.UTF_8);
        Macro m = Macro.fromJson(new JSONObject(text));
        m.name = name;
        return m;
    }

    public boolean delete(String name) {
        return file(name).delete();
    }

    public boolean rename(String from, String to) {
        File target = file(to);
        if (target.exists()) {
            return false;
        }
        return file(from).renameTo(target);
    }

    /** Primeiro nome livre no formato "Macro 1", "Macro 2"... */
    public String nextAutoName() {
        for (int i = 1; i < 100000; i++) {
            String n = "Macro " + i;
            if (!exists(n)) {
                return n;
            }
        }
        return "Macro " + System.currentTimeMillis();
    }

    /** Deixa só caracteres seguros para nome de arquivo. */
    public static String clean(String raw) {
        StringBuilder sb = new StringBuilder();
        String s = raw == null ? "" : raw.trim();
        for (int i = 0; i < s.length() && sb.length() < 40; i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == ' ' || c == '_' || c == '-') {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    private File file(String name) {
        return new File(dir, name + EXT);
    }
}

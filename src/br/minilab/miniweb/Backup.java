package br.minilab.miniweb;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Backup das configurações (SharedPreferences) e da pasta de dados (capas escolhidas, fotos da tela, saves)
 * em /sdcard/miniWEB-backup. Serve para reinstalar o app (ex.: troca da chave de assinatura) sem perder nada.
 */
final class Backup {
    private Backup() { }

    static File pasta() {
        return new File(Environment.getExternalStorageDirectory(), "miniWEB-backup");
    }

    static boolean existe() {
        return new File(pasta(), "config.json").isFile();
    }

    static File exportar(Context c) throws Exception {
        File destino = pasta();
        if (!destino.isDirectory() && !destino.mkdirs()) throw new IOException("sem permissão para criar " + destino);
        JSONObject j = new JSONObject();
        for (Map.Entry<String, ?> e : Prefs.sp(c).getAll().entrySet()) {
            if (soDesteAparelho(e.getKey())) continue;
            Object v = e.getValue();
            JSONObject item = new JSONObject();
            if (v instanceof Boolean) item.put("t", "b");
            else if (v instanceof Integer) item.put("t", "i");
            else if (v instanceof Long) item.put("t", "l");
            else if (v instanceof Float) item.put("t", "f");
            else if (v instanceof Set) {
                item.put("t", "s");
                v = new JSONArray((Set<?>) v);
            } else item.put("t", "str");
            item.put("v", v instanceof Float ? ((Float) v).doubleValue() : v);
            j.put(e.getKey(), item);
        }
        Prefs.gravarAtomico(new File(destino, "config.json"), j.toString(1));
        copiar(Prefs.pastaDados(c), new File(destino, "dados"));
        return destino;
    }

    static void importar(Context c) throws Exception {
        File origem = pasta();
        JSONObject j = new JSONObject(new String(Biblioteca.ler(new FileInputStream(new File(origem, "config.json"))),
                StandardCharsets.UTF_8));
        SharedPreferences.Editor ed = Prefs.sp(c).edit().clear();
        Iterator<String> it = j.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (soDesteAparelho(k)) continue;
            JSONObject item = j.getJSONObject(k);
            switch (item.getString("t")) {
                case "b": ed.putBoolean(k, item.getBoolean("v")); break;
                case "i": ed.putInt(k, item.getInt("v")); break;
                case "l": ed.putLong(k, item.getLong("v")); break;
                case "f": ed.putFloat(k, (float) item.getDouble("v")); break;
                case "s": {
                    JSONArray a = item.getJSONArray("v");
                    Set<String> s = new HashSet<>();
                    for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                    ed.putStringSet(k, s);
                    break;
                }
                default: ed.putString(k, item.getString("v"));
            }
        }
        if (!ed.commit()) throw new IOException("não consegui gravar as configurações");
        // a pasta de dados pode ter mudado com as configurações restauradas
        copiar(new File(origem, "dados"), Prefs.pastaDados(c));
    }

    /**
     * Marcas que descrevem o armazenamento interno da WebView (que some ao reinstalar). Restaurá-las faria o app
     * achar que o .sav.json já foi carregado e o jogo abriria vazio, sobrescrevendo o save.
     */
    private static boolean soDesteAparelho(String chave) {
        // idcache: caminho → id do conteúdo, refeito sozinho (e os caminhos podem mudar em outro aparelho)
        return chave.startsWith("savehash:") || chave.startsWith("limpar:") || chave.equals("idcache");
    }

    /** Copia a pasta inteira, menos o cache de miniaturas (refeito sozinho). */
    private static void copiar(File de, File para) throws IOException {
        File[] fs = de.listFiles();
        if (fs == null) return;
        if (!para.isDirectory() && !para.mkdirs()) throw new IOException("sem permissão para criar " + para);
        for (File f : fs) {
            if (f.isDirectory()) {
                copiar(f, new File(para, f.getName()));
            } else if (!f.getName().matches("[0-9a-f]+_.*") && !f.getName().endsWith(".tmp")) {
                try (InputStream in = new FileInputStream(f); OutputStream out = new FileOutputStream(new File(para, f.getName()))) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
            }
        }
    }
}

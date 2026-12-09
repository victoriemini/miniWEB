package br.minilab.miniweb;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Preferências do app e as pastas que dependem delas. */
final class Prefs {
    static final String SAVE_DADOS = "dados";
    static final String SAVE_AO_LADO = "ao_lado";
    static final String SAVE_PERSONALIZADA = "personalizada";

    private Prefs() { }

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("miniweb", Context.MODE_PRIVATE);
    }

    static boolean assistenteFeito(Context c) { return sp(c).getBoolean("assistente", false); }
    static void setAssistenteFeito(Context c, boolean v) { sp(c).edit().putBoolean("assistente", v).apply(); }

    static boolean podeLerArquivos() {
        return Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    }

    // ---------------------------------------------------------------- pasta de dados

    /** "" = padrão (Android/data/br.minilab.miniweb/files). */
    static String pastaDadosEscolhida(Context c) { return sp(c).getString("dados", ""); }
    static void setPastaDados(Context c, String p) { sp(c).edit().putString("dados", p == null ? "" : p).apply(); }

    static File pastaDados(Context c) {
        String p = pastaDadosEscolhida(c);
        File f = null;
        if (!p.isEmpty() && podeLerArquivos()) {
            f = new File(p);
            if (!f.isDirectory() && !f.mkdirs()) f = null;
        }
        if (f == null) f = c.getExternalFilesDir(null);
        if (f == null) f = c.getFilesDir();
        return f;
    }

    static File sub(Context c, String nome) {
        File f = new File(pastaDados(c), nome);
        f.mkdirs();
        return f;
    }

    static File pastaCapas(Context c) {
        File f = new File(c.getCacheDir(), "capas");
        f.mkdirs();
        return f;
    }

    // ---------------------------------------------------------------- saves

    static String modoSave(Context c) { return sp(c).getString("saveModo", SAVE_DADOS); }
    static void setModoSave(Context c, String m) { sp(c).edit().putString("saveModo", m).apply(); }
    static String pastaSavePersonalizada(Context c) { return sp(c).getString("saveDir", ""); }
    static void setPastaSavePersonalizada(Context c, String p) { sp(c).edit().putString("saveDir", p).apply(); }

    /**
     * Arquivo de save de um jogo. caminhoJogo pode ser null (aberto só por content://).
     * Nas pastas que o usuário vê (ao lado do jogo, personalizada) o arquivo leva o nome do jogo;
     * na pasta de dados, a chave (sobrevive a renomear o jogo).
     */
    static File arquivoSave(Context c, String caminhoJogo, String nomeBase, String chave) {
        String modo = modoSave(c);
        if (SAVE_AO_LADO.equals(modo) && caminhoJogo != null && podeLerArquivos()) {
            File pai = new File(caminhoJogo).getParentFile();
            if (pai != null) return new File(pai, nomeBase + ".sav.json");
        }
        if (SAVE_PERSONALIZADA.equals(modo) && podeLerArquivos()) {
            String p = pastaSavePersonalizada(c);
            if (!p.isEmpty()) {
                File d = new File(p);
                if (d.isDirectory() || d.mkdirs()) return new File(d, nomeBase + ".sav.json");
            }
        }
        return new File(sub(c, "saves"), Ident.arquivo(chave) + ".sav.json");
    }

    static String descricaoSave(Context c) {
        String m = modoSave(c);
        if (SAVE_AO_LADO.equals(m)) return "Ao lado do jogo";
        if (SAVE_PERSONALIZADA.equals(m)) {
            String p = pastaSavePersonalizada(c);
            return "Personalizada: " + (p.isEmpty() ? "(escolha a pasta)" : p);
        }
        return "Na pasta de dados: " + new File(pastaDados(c), "saves").getPath();
    }

    // ---------------------------------------------------------------- biblioteca

    static final class Pasta {
        final String caminho;
        final boolean subpastas;
        Pasta(String caminho, boolean subpastas) { this.caminho = caminho; this.subpastas = subpastas; }
    }

    static List<Pasta> pastas(Context c) {
        List<Pasta> r = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("pastas", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                r.add(new Pasta(o.getString("caminho"), o.optBoolean("subpastas", true)));
            }
        } catch (Exception ignorado) { }
        return r;
    }

    static void setPastas(Context c, List<Pasta> l) {
        JSONArray a = new JSONArray();
        try {
            for (Pasta p : l) a.put(new JSONObject().put("caminho", p.caminho).put("subpastas", p.subpastas));
        } catch (Exception ignorado) { }
        sp(c).edit().putString("pastas", a.toString()).apply();
    }

    static void adicionarPasta(Context c, String caminho, boolean subpastas) {
        List<Pasta> l = pastas(c);
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).caminho.equals(caminho)) { l.remove(i); break; }
        }
        l.add(new Pasta(caminho, subpastas));
        setPastas(c, l);
    }

    static List<String> jogosAvulsos(Context c) {
        List<String> r = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("jogos", "[]"));
            for (int i = 0; i < a.length(); i++) r.add(a.getString(i));
        } catch (Exception ignorado) { }
        return r;
    }

    static void setJogosAvulsos(Context c, List<String> l) {
        sp(c).edit().putString("jogos", new JSONArray(l).toString()).apply();
    }

    static String modoGrade(Context c) { return sp(c).getString("grade", "grande"); }
    static void setModoGrade(Context c, String m) { sp(c).edit().putString("grade", m).apply(); }
    static String ordem(Context c) { return sp(c).getString("ordem", "az"); }
    static void setOrdem(Context c, String m) { sp(c).edit().putString("ordem", m).apply(); }

    static long jogadoEm(Context c, String chave) {
        try { return new JSONObject(sp(c).getString("jogados", "{}")).optLong(chave, 0); }
        catch (Exception e) { return 0; }
    }

    // ---------------------------------------------------------------- favoritos e tempo de jogo (por chave)

    static boolean favorito(Context c, String chave) {
        try { return new JSONObject(sp(c).getString("favoritos", "{}")).has(chave); }
        catch (Exception e) { return false; }
    }

    static void setFavorito(Context c, String chave, boolean sim) {
        try {
            JSONObject o = new JSONObject(sp(c).getString("favoritos", "{}"));
            if (sim) o.put(chave, System.currentTimeMillis()); else o.remove(chave);
            sp(c).edit().putString("favoritos", o.toString()).apply();
        } catch (Exception ignorado) { }
    }

    /** Tempo de jogo acumulado, em milissegundos. */
    static long tempoJogado(Context c, String chave) {
        try { return new JSONObject(sp(c).getString("tempos", "{}")).optLong(chave, 0); }
        catch (Exception e) { return 0; }
    }

    static synchronized void somarTempo(Context c, String chave, long ms) {
        if (chave == null || ms <= 0) return;
        try {
            JSONObject o = new JSONObject(sp(c).getString("tempos", "{}"));
            o.put(chave, o.optLong(chave, 0) + ms);
            sp(c).edit().putString("tempos", o.toString()).apply();
        } catch (Exception ignorado) { }
    }

    static void marcarJogado(Context c, String chave) {
        try {
            JSONObject o = new JSONObject(sp(c).getString("jogados", "{}"));
            o.put(chave, System.currentTimeMillis());
            sp(c).edit().putString("jogados", o.toString()).apply();
        } catch (Exception ignorado) { }
    }

    // ---------------------------------------------------------------- caminhos vindos do seletor do Android

    static String caminhoDaArvore(Uri u) {
        try { return caminhoDoId(DocumentsContract.getTreeDocumentId(u)); }
        catch (Exception e) { return null; }
    }

    static String caminhoDoDocumento(Uri u) {
        try { return caminhoDoId(DocumentsContract.getDocumentId(u)); }
        catch (Exception e) { return null; }
    }

    private static String caminhoDoId(String id) {
        if (id == null) return null;
        if (id.startsWith("raw:")) return id.substring(4);
        int k = id.indexOf(':');
        if (k < 0) return null;
        String vol = id.substring(0, k), resto = id.substring(k + 1);
        String base;
        if ("primary".equalsIgnoreCase(vol)) base = Environment.getExternalStorageDirectory().getPath();
        else if (vol.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) base = "/storage/" + vol;
        else return null;   // Downloads, Drive etc.: sem caminho de arquivo
        return resto.isEmpty() ? base : base + "/" + resto;
    }

    // ---------------------------------------------------------------- utilidades

    static void gravarAtomico(File f, String conteudo) throws IOException {
        File pai = f.getParentFile();
        if (pai != null) pai.mkdirs();
        File tmp = new File(pai, f.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(conteudo.getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            if (!tmp.renameTo(f)) throw new IOException("não consegui gravar " + f);
        }
    }
}

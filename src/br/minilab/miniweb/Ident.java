package br.minilab.miniweb;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Identidade de cada jogo: a chave usada para guardar save, configurações, capa e "jogado em".
 *
 * <p>Formato {@code fonte:id}. O id vem do {@code miniweb.json} do jogo (campo "id", ex.: {@code flashpoint:<uuid>},
 * {@code itch:<id>}) ou, sem ele, de uma impressão digital do conteúdo ({@code local:<hash>}): renomear ou mover o
 * arquivo não muda a chave.</p>
 *
 * <p>Quando o conteúdo muda (jogo atualizado no mesmo lugar), a chave nova herda a antiga pelo nome do arquivo, para
 * o save não se perder. Na 1ª vez que uma chave aparece, os dados guardados pelo nome (versões até a 0.8) são movidos
 * para ela.</p>
 */
final class Ident {
    private static final String TAG = "miniWEB";
    private static final String K_CACHE = "idcache";    // caminho → {t, n, k}: evita reler o arquivo (só deste aparelho)
    private static final String K_IDS = "ids";          // id do conteúdo → chave de armazenamento
    private static final String K_APELIDOS = "apelidos"; // nome do arquivo → {s: chave, p: caminho}

    private Ident() { }

    /** Nome do arquivo sem .web/.swf. */
    static String nomeBase(String arquivo) {
        String low = arquivo.toLowerCase(Locale.ROOT);
        if (low.endsWith(".web") || low.endsWith(".swf")) return arquivo.substring(0, arquivo.length() - 4);
        return arquivo;
    }

    static boolean ehSwf(File f) {
        return f.getName().toLowerCase(Locale.ROOT).endsWith(".swf");
    }

    /** Chave de armazenamento do jogo. Lê o arquivo na 1ª vez: chame fora da thread de interface. */
    static synchronized String chave(Context c, File f) {
        SharedPreferences sp = Prefs.sp(c);
        String id = idDoConteudo(c, f);
        String nome = nomeBase(f.getName());
        try {
            JSONObject ids = new JSONObject(sp.getString(K_IDS, "{}"));
            JSONObject apelidos = new JSONObject(sp.getString(K_APELIDOS, "{}"));
            String s = ids.optString(id, "");
            if (s.isEmpty()) {
                JSONObject a = apelidos.optJSONObject(nome);
                String antigo = a != null ? a.optString("p", "") : "";
                if (a != null && (antigo.equals(f.getAbsolutePath()) || !new File(antigo).exists())) {
                    s = a.optString("s", id);       // mesmo arquivo com conteúdo novo (atualização)
                    Log.d(TAG, "ident: " + id + " herda " + s + " (" + nome + ")");
                } else {
                    s = id;
                    migrarLegado(c, nome, f, s);
                }
                ids.put(id, s);
            }
            JSONObject a = apelidos.optJSONObject(nome);
            if (a == null || !s.equals(a.optString("s")) || !f.getAbsolutePath().equals(a.optString("p"))) {
                apelidos.put(nome, new JSONObject().put("s", s).put("p", f.getAbsolutePath()));
            }
            sp.edit().putString(K_IDS, ids.toString()).putString(K_APELIDOS, apelidos.toString()).apply();
            return s;
        } catch (Exception e) {
            Log.w(TAG, "ident: falha", e);
            return id;
        }
    }

    /** Nome seguro para arquivo (sem ':' etc.). */
    static String arquivo(String chave) {
        return Controles.arquivoSeguro(chave);
    }

    // ---------------------------------------------------------------- id do conteúdo

    private static String idDoConteudo(Context c, File f) {
        SharedPreferences sp = Prefs.sp(c);
        String p = f.getAbsolutePath();
        try {
            JSONObject cache = new JSONObject(sp.getString(K_CACHE, "{}"));
            JSONObject e = cache.optJSONObject(p);
            if (e != null && e.optLong("t") == f.lastModified() && e.optLong("n") == f.length()) {
                return e.getString("k");
            }
            String k = calcular(f);
            cache.put(p, new JSONObject().put("t", f.lastModified()).put("n", f.length()).put("k", k));
            sp.edit().putString(K_CACHE, cache.toString()).apply();
            return k;
        } catch (Exception ex) {
            return calcular(f);
        }
    }

    /** Lido do arquivo: "id" do miniweb.json, senão impressão digital (zip: nomes+CRC do índice; swf: bytes). */
    static String calcular(File f) {
        try {
            if (ehSwf(f)) return "local:" + hash(f);
            try (ZipFile z = new ZipFile(f)) {
                ZipEntry cfg = z.getEntry(Biblioteca.raiz(z) + "miniweb.json");
                if (cfg != null) {
                    try (InputStream in = z.getInputStream(cfg)) {
                        String id = new JSONObject(new String(Biblioteca.ler(in), StandardCharsets.UTF_8))
                                .optString("id", "").trim();
                        if (id.matches("[a-z0-9]+:[A-Za-z0-9._-]+")) return id;
                    }
                }
                List<String> l = new ArrayList<>();
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory() || e.getName().startsWith("__MACOSX/")) continue;
                    l.add(e.getName() + "|" + Long.toHexString(e.getCrc()) + "|" + e.getSize());
                }
                Collections.sort(l);
                MessageDigest md = MessageDigest.getInstance("SHA-1");
                for (String s : l) md.update((s + "\n").getBytes(StandardCharsets.UTF_8));
                return "local:" + hex(md.digest()).substring(0, 16);
            }
        } catch (Exception e) {
            // arquivo ilegível: usa o nome (comportamento antigo)
            return "nome:" + Controles.arquivoSeguro(nomeBase(f.getName())).replaceAll("[^A-Za-z0-9._-]", "_");
        }
    }

    private static String hash(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) != -1) md.update(b, 0, n);
        }
        return hex(md.digest()).substring(0, 16);
    }

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format(Locale.ROOT, "%02x", x));
        return sb.toString();
    }

    // ---------------------------------------------------------------- migração (dados guardados pelo nome)

    private static void migrarLegado(Context c, String nome, File f, String s) {
        String velho = Controles.arquivoSeguro(nome), novo = arquivo(s);
        int n = 0;
        n += mover(new File(Prefs.sub(c, "jogos"), velho + ".json"), new File(Prefs.sub(c, "jogos"), novo + ".json"));
        n += mover(new File(Prefs.sub(c, "capas"), velho + ".png"), new File(Prefs.sub(c, "capas"), novo + ".png"));
        n += mover(new File(Prefs.sub(c, "capas"), velho + ".tela.png"), new File(Prefs.sub(c, "capas"), novo + ".tela.png"));
        n += mover(new File(Prefs.sub(c, "saves"), nome + ".sav.json"), new File(Prefs.sub(c, "saves"), novo + ".sav.json"));
        SharedPreferences sp = Prefs.sp(c);
        SharedPreferences.Editor ed = sp.edit();
        // a origem da WebView muda junto com a chave: sem a marca antiga, o .sav.json é restaurado na 1ª abertura
        ed.remove("savehash:" + nome);
        if (sp.getBoolean("limpar:" + nome, false)) {
            ed.remove("limpar:" + nome).putBoolean("limpar:" + s, true);
            n++;
        }
        try {
            JSONObject j = new JSONObject(sp.getString("jogados", "{}"));
            if (j.has(f.getPath())) {
                j.put(s, j.getLong(f.getPath()));
                j.remove(f.getPath());
                ed.putString("jogados", j.toString());
                n++;
            }
        } catch (Exception ignorado) { }
        ed.apply();
        if (n > 0) Log.d(TAG, "ident: migrados " + n + " itens de \"" + nome + "\" para " + s);
    }

    private static int mover(File de, File para) {
        if (!de.isFile() || para.exists()) return 0;
        return de.renameTo(para) ? 1 : 0;
    }
}

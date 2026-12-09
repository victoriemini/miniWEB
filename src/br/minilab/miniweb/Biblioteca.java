package br.minilab.miniweb;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Acha os jogos (.web e .swf) nas pastas da biblioteca e extrai capas. */
final class Biblioteca {
    private Biblioteca() { }

    static final class Jogo {
        final File arquivo;
        final String nome;      // nome do arquivo sem .web/.swf
        final String chave;     // identidade (save, config, capa): ver Ident
        final String titulo;    // antes do primeiro " (" ou " ["
        final String etiquetas; // o resto: (BR) [gameJAM] ...
        final boolean avulso;
        final String chaveBusca;

        boolean flash() { return Ident.ehSwf(arquivo); }

        Jogo(Context c, File f, boolean avulso) {
            arquivo = f;
            this.avulso = avulso;
            nome = Ident.nomeBase(f.getName());
            chave = Ident.chave(c, f);
            int k = corte(nome);
            titulo = k > 0 ? nome.substring(0, k).trim() : nome;
            etiquetas = k > 0 ? nome.substring(k).trim() : "";
            chaveBusca = normalizar(nome);
        }
    }

    private static int corte(String s) {
        int a = s.indexOf(" ("), b = s.indexOf(" [");
        if (a < 0) return b;
        if (b < 0) return a;
        return Math.min(a, b);
    }

    static String normalizar(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT);
    }

    static List<Jogo> varrer(Context c) {
        List<Jogo> r = new ArrayList<>();
        Set<String> vistos = new HashSet<>();
        if (!Prefs.podeLerArquivos()) return r;
        for (Prefs.Pasta p : Prefs.pastas(c)) {
            varrerPasta(c, new File(p.caminho), p.subpastas ? 8 : 0, r, vistos);
        }
        for (String s : Prefs.jogosAvulsos(c)) {
            File f = new File(s);
            if (f.isFile() && vistos.add(f.getAbsolutePath())) r.add(new Jogo(c, f, true));
        }
        return r;
    }

    static boolean ehJogo(String nome) {
        String n = nome.toLowerCase(Locale.ROOT);
        return n.endsWith(".web") || n.endsWith(".swf");
    }

    private static void varrerPasta(Context c, File d, int profundidade, List<Jogo> r, Set<String> vistos) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (profundidade > 0) varrerPasta(c, f, profundidade - 1, r, vistos);
            } else if (ehJogo(n) && vistos.add(f.getAbsolutePath())) {
                r.add(new Jogo(c, f, false));
            }
        }
    }

    static void ordenar(Context c, List<Jogo> l) {
        final String o = Prefs.ordem(c);
        Collections.sort(l, (x, y) -> {
            switch (o) {
                case "za": return y.chaveBusca.compareTo(x.chaveBusca);
                case "recentes": return Long.compare(Prefs.jogadoEm(c, y.chave), Prefs.jogadoEm(c, x.chave));
                case "novos": return Long.compare(y.arquivo.lastModified(), x.arquivo.lastModified());
                default: return x.chaveBusca.compareTo(y.chaveBusca);
            }
        });
    }

    // ---------------------------------------------------------------- capas

    private static final String[] NOMES_CAPA = {"capa.png", "capa.jpg", "cover.png", "cover.jpg",
            "thumbnail.png", "thumbnail.jpg", "icon.png", "favicon.png", "index.icon.png",
            "index.apple-touch-icon.png", "apple-touch-icon.png", "icon.jpg", "logo.png",
            "icons/icon-512.png", "icons/icon-256.png", "icons/icon-128.png", "icon/icon.png",
            "TemplateData/favicon.png", "index.png", "splash.png", "title.png"};
    private static final java.util.regex.Pattern IMG_HTML = java.util.regex.Pattern.compile(
            "<(?:meta[^>]+property=[\"']og:image[\"'][^>]+content|link[^>]+rel=[\"'](?:apple-touch-icon|icon)[\"'][^>]+href)=[\"']([^\"']+)[\"']",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Capa escolhida pelo usuário (fica na pasta de dados). */
    static File capaEscolhida(Context c, String chave) {
        return new File(Prefs.sub(c, "capas"), Ident.arquivo(chave) + ".png");
    }

    /** Foto da tela tirada pelo player na 1ª vez que o jogo roda. */
    static File fotoDaTela(Context c, String chave) {
        return new File(Prefs.sub(c, "capas"), Ident.arquivo(chave) + ".tela.png");
    }

    static File imagemAoLado(Jogo j) {
        File pai = j.arquivo.getParentFile();
        for (String ext : new String[]{".png", ".jpg", ".jpeg", ".webp"}) {
            File f = new File(pai, j.nome + ext);
            if (f.isFile()) return f;
        }
        return null;
    }

    /** Apaga as miniaturas em cache de um jogo (depois de trocar a capa). */
    static void esquecerCapa(Context c, File arquivo) {
        String pre = Integer.toHexString(arquivo.getAbsolutePath().hashCode()) + "_";
        File[] fs = Prefs.pastaCapas(c).listFiles();
        if (fs != null) for (File f : fs) if (f.getName().startsWith(pre)) f.delete();
    }

    /**
     * Capa em cache (gera se precisar). Pode ser lento: chame fora da thread de interface.
     * Ordem: escolhida > imagem ao lado do .web > dentro do .web > foto da tela.
     */
    static Bitmap capa(Context c, Jogo j, int lado) {
        File escolhida = capaEscolhida(c, j.chave);
        File aoLado = imagemAoLado(j);
        File foto = fotoDaTela(c, j.chave);
        long fonte = Math.max(j.arquivo.lastModified(), Math.max(escolhida.lastModified(),
                Math.max(foto.lastModified(), aoLado != null ? aoLado.lastModified() : 0)));
        File cache = new File(Prefs.pastaCapas(c),
                Integer.toHexString(j.arquivo.getAbsolutePath().hashCode()) + "_" + lado + ".png");
        if (cache.exists() && cache.lastModified() >= fonte) {
            Bitmap b = BitmapFactory.decodeFile(cache.getPath());
            if (b != null) return b;
        }
        byte[] img = null;
        if (escolhida.isFile()) img = lerArquivo(escolhida);
        if (img == null && aoLado != null) img = lerArquivo(aoLado);
        if (img == null && !j.flash()) img = capaDoZip(j.arquivo);
        if (img == null && foto.isFile()) img = lerArquivo(foto);
        if (img == null) return null;
        Bitmap b = reduzir(img, lado);
        if (b == null) return null;
        try (FileOutputStream o = new FileOutputStream(cache)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        } catch (Exception ignorado) { }
        return b;
    }

    /** Imagens dentro do .web (para escolher a capa), da maior para a menor. */
    static List<String> imagensDoZip(File f, int minimo, int maximo) {
        final List<String> nomes = new ArrayList<>();
        if (Ident.ehSwf(f)) return nomes;
        final java.util.Map<String, Integer> area = new java.util.HashMap<>();
        try (ZipFile z = new ZipFile(f)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                String low = n.toLowerCase(Locale.ROOT);
                if (e.isDirectory() || n.startsWith("__MACOSX/")) continue;
                if (!(low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg")
                        || low.endsWith(".webp") || low.endsWith(".gif"))) continue;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = z.getInputStream(e)) {
                    BitmapFactory.decodeStream(in, null, o);
                }
                if (o.outWidth < minimo || o.outHeight < minimo) continue;
                nomes.add(n);
                area.put(n, o.outWidth * o.outHeight);
            }
        } catch (Exception ignorado) { }
        Collections.sort(nomes, (a, b) -> area.get(b) - area.get(a));
        return nomes.size() > maximo ? new ArrayList<>(nomes.subList(0, maximo)) : nomes;
    }

    static byte[] lerDoZip(File f, String nome) {
        try (ZipFile z = new ZipFile(f)) {
            ZipEntry e = z.getEntry(nome);
            return e != null ? ler(z.getInputStream(e)) : null;
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap miniatura(byte[] img, int lado) {
        return img == null ? null : reduzir(img, lado);
    }

    /** Grava uma imagem como PNG de no máximo 'lado' px. */
    static void gravarPng(Bitmap b, File destino, int lado) throws java.io.IOException {
        int w = b.getWidth(), h = b.getHeight();
        float k = Math.min(1f, lado / (float) Math.max(w, h));
        Bitmap r = k < 1f ? Bitmap.createScaledBitmap(b, Math.round(w * k), Math.round(h * k), true) : b;
        File pai = destino.getParentFile();
        if (pai != null) pai.mkdirs();
        File tmp = new File(pai, destino.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            r.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
        if (!tmp.renameTo(destino)) {
            destino.delete();
            if (!tmp.renameTo(destino)) throw new java.io.IOException("não consegui gravar " + destino);
        }
    }

    /** O que dá para saber do arquivo do jogo, para a página do jogo. */
    static final class Info {
        JSONObject cfg = new JSONObject();   // miniweb.json (vazio se não houver)
        String motor;                        // motor detectado pelos arquivos (ou null)
        int arquivos;
    }

    static Info info(File f) {
        Info r = new Info();
        if (Ident.ehSwf(f)) {
            r.motor = "Flash";
            r.arquivos = 1;
            return r;
        }
        try (ZipFile z = new ZipFile(f)) {
            String raiz = raiz(z);
            ZipEntry cfg = z.getEntry(raiz + "miniweb.json");
            if (cfg != null) r.cfg = new JSONObject(new String(ler(z.getInputStream(cfg)), StandardCharsets.UTF_8));
            Enumeration<? extends ZipEntry> es = z.entries();
            String motor = null;
            while (es.hasMoreElements()) {
                String n = es.nextElement().getName().toLowerCase(Locale.ROOT);
                r.arquivos++;
                if (motor != null) continue;
                if (n.endsWith("gdjs.js") || n.contains("/gdjs/") || n.startsWith("gdjs")) motor = "GDevelop";
                else if (n.endsWith(".loader.js") || n.endsWith(".framework.js") || n.endsWith(".framework.js.gz")
                        || n.endsWith(".framework.js.br")) motor = "Unity";
                else if (n.endsWith("c3runtime.js") || n.endsWith("c2runtime.js")) motor = "Construct";
                else if (n.endsWith(".pck")) motor = "Godot";
                else if (n.endsWith("rpg_core.js") || n.endsWith("rmmz_core.js")) motor = "RPG Maker";
                else if (n.endsWith("phaser.min.js") || n.endsWith("phaser.js")) motor = "Phaser";
                else if (n.endsWith(".swf")) motor = "Flash";
            }
            r.motor = motor;
        } catch (Exception ignorado) { }
        return r;
    }

    private static byte[] capaDoZip(File f) {
        try (ZipFile z = new ZipFile(f)) {
            String raiz = raiz(z);
            ZipEntry cfg = z.getEntry(raiz + "miniweb.json");
            if (cfg != null) {
                JSONObject o = new JSONObject(new String(ler(z.getInputStream(cfg)), StandardCharsets.UTF_8));
                String capa = o.optString("capa", "");
                if (!capa.isEmpty()) {
                    ZipEntry e = z.getEntry(raiz + capa);
                    if (e != null) return ler(z.getInputStream(e));
                }
            }
            for (String n : NOMES_CAPA) {
                ZipEntry e = z.getEntry(raiz + n);
                if (e != null) return ler(z.getInputStream(e));
            }
            ZipEntry idx = z.getEntry(raiz + "index.html");
            if (idx != null) {
                java.util.regex.Matcher m = IMG_HTML.matcher(new String(ler(z.getInputStream(idx)), StandardCharsets.UTF_8));
                while (m.find()) {
                    String src = m.group(1).replaceFirst("^\\./", "");
                    if (src.contains("://") || src.startsWith("data:")) continue;
                    ZipEntry e = z.getEntry(raiz + src);
                    if (e != null) return ler(z.getInputStream(e));
                }
            }
            for (String m : new String[]{"manifest.webmanifest", "manifest.json"}) {
                ZipEntry e = z.getEntry(raiz + m);
                if (e == null) continue;
                JSONArray icons = new JSONObject(new String(ler(z.getInputStream(e)), StandardCharsets.UTF_8))
                        .optJSONArray("icons");
                if (icons == null) continue;
                String melhor = null;
                int maior = -1;
                for (int i = 0; i < icons.length(); i++) {
                    JSONObject ic = icons.getJSONObject(i);
                    String sizes = ic.optString("sizes", "0x0");
                    int t = 0;
                    try { t = Integer.parseInt(sizes.split("[xX ]")[0]); } catch (Exception ignorado) { }
                    if (t > maior) { maior = t; melhor = ic.optString("src", null); }
                }
                if (melhor != null) {
                    ZipEntry ie = z.getEntry(raiz + melhor.replaceFirst("^\\./", ""));
                    if (ie != null) return ler(z.getInputStream(ie));
                }
            }
        } catch (Exception ignorado) { }
        return null;
    }

    /** Pasta (dentro do zip) onde está o index.html mais raso. */
    static String raiz(ZipFile z) {
        String melhor = null;
        int prof = Integer.MAX_VALUE;
        Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName();
            if (n.startsWith("__MACOSX/")) continue;
            String low = n.toLowerCase(Locale.ROOT);
            if (low.equals("index.html") || low.endsWith("/index.html")) {
                int d = n.length() - n.replace("/", "").length();
                if (d < prof) { prof = d; melhor = n; }
            }
        }
        if (melhor == null) return "";
        int k = melhor.lastIndexOf('/');
        return k >= 0 ? melhor.substring(0, k + 1) : "";
    }

    private static Bitmap reduzir(byte[] img, int lado) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(img, 0, img.length, o);
        int amostra = 1;
        while (o.outWidth / (amostra * 2) >= lado && o.outHeight / (amostra * 2) >= lado) amostra *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = amostra;
        return BitmapFactory.decodeByteArray(img, 0, img.length, o);
    }

    private static byte[] lerArquivo(File f) {
        try { return ler(new java.io.FileInputStream(f)); } catch (Exception e) { return null; }
    }

    static byte[] ler(InputStream in) throws java.io.IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = s.read(b)) != -1) out.write(b, 0, n);
            return out.toByteArray();
        }
    }
}

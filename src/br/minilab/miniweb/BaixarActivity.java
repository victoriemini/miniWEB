package br.minilab.miniweb;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Adicionar jogo por URL. Acha o endereço do jogo (no itch.io, o iframe), abre o jogo online e
 * grava cada arquivo que ele pede enquanto o usuário joga um pouco; no fim empacota tudo num .web.
 */
public class BaixarActivity extends Base {
    private static final String TAG = "miniWEB";
    private static final Pattern ITCH_IFRAME = Pattern.compile(
            "((?:https?:)?//[a-z0-9.-]*itch\\.zone/html/[0-9]+/[^\"'\\s<>]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern META = Pattern.compile("<meta\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATRIB = Pattern.compile("([a-zA-Z:-]+)\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern TITLE = Pattern.compile("<title>([^<]+)</title>", Pattern.CASE_INSENSITIVE);

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout painel, barra;
    private EditText campo;
    private Button abrir;
    private TextView estado, contador;
    private WebView web;

    // gravação
    private File pastaGravacao;
    private volatile String base;           // https://host/caminho/ (termina em /)
    private volatile String basePath;       // /caminho/
    private volatile String host;
    private String pagina = "index.html";
    private String titulo = "", capaUrl = null;
    private final Map<String, File> gravados = new ConcurrentHashMap<>();
    private final Set<String> externos = ConcurrentHashMap.newKeySet();
    private final Map<String, Object> travas = new ConcurrentHashMap<>();
    private volatile long bytes = 0;
    private volatile boolean completando = false;
    private String agente;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int p = Ui.dp(this, 16);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(Ui.FUNDO);

        painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setPadding(p, p, p, p);
        painel.addView(Ui.titulo(this, "Adicionar por URL"));
        painel.addView(Ui.texto(this, "Cole o endereço da página do jogo (itch.io ou outro site) ou o endereço do próprio jogo.", 14, Ui.TEXTO2));
        campo = new EditText(this);
        campo.setSingleLine(true);
        campo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        campo.setHint("https://autor.itch.io/jogo");
        campo.setHintTextColor(Ui.TEXTO2);
        campo.setTextColor(Ui.TEXTO);
        campo.setBackground(Ui.fundoFocavel(this, Ui.SUPERFICIE, 12));
        campo.setPadding(p, p / 2, p, p / 2);
        LinearLayout.LayoutParams lc = new LinearLayout.LayoutParams(-1, -2);
        lc.topMargin = p / 2;
        painel.addView(campo, lc);
        abrir = Ui.botao(this, "Abrir e gravar", true);
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(-2, -2);
        la.topMargin = p / 2;
        painel.addView(abrir, la);
        estado = Ui.texto(this, "", 14, Ui.TEXTO2);
        estado.setPadding(0, p / 2, 0, 0);
        painel.addView(estado);
        col.addView(painel);

        barra = new LinearLayout(this);
        barra.setPadding(p / 2, p / 4, p / 2, p / 4);
        barra.setGravity(android.view.Gravity.CENTER_VERTICAL);
        barra.setBackgroundColor(Ui.SUPERFICIE);
        contador = Ui.texto(this, "", 13, Ui.TEXTO);
        barra.addView(contador, new LinearLayout.LayoutParams(0, -2, 1f));
        Button cancelar = Ui.botao(this, "Cancelar", false);
        Button concluir = Ui.botao(this, "Concluir", true);
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(-2, -2);
        lb.leftMargin = p / 2;
        barra.addView(cancelar);
        barra.addView(concluir, lb);
        barra.setVisibility(View.GONE);
        col.addView(barra);

        web = new WebView(this);
        web.setVisibility(View.GONE);
        col.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(col);

        agente = WebSettings.getDefaultUserAgent(this);
        pastaGravacao = new File(getCacheDir(), "gravacao");
        apagar(pastaGravacao);

        String inicial = textoDoIntent(getIntent());
        if (inicial == null) inicial = textoDaAreaDeTransferencia();
        if (inicial != null) campo.setText(inicial);

        abrir.setOnClickListener(v -> resolver());
        cancelar.setOnClickListener(v -> finish());
        concluir.setOnClickListener(v -> concluir());
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        apagar(pastaGravacao);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (web.getVisibility() == View.VISIBLE) {
            Ui.dialogo(this).setTitle("Parar a gravação?").setMessage("Os arquivos gravados serão descartados.")
                    .setPositiveButton("Descartar", (d, w) -> finish())
                    .setNegativeButton("Continuar", null).show();
        } else {
            super.onBackPressed();
        }
    }

    private static String acharUrl(String s) {
        if (s == null) return null;
        Matcher m = Pattern.compile("https?://\\S+").matcher(s);
        return m.find() ? m.group() : null;
    }

    private String textoDoIntent(Intent i) {
        if (i == null || !Intent.ACTION_SEND.equals(i.getAction())) return null;
        return acharUrl(i.getStringExtra(Intent.EXTRA_TEXT));
    }

    private String textoDaAreaDeTransferencia() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData c = cm != null ? cm.getPrimaryClip() : null;
            if (c == null || c.getItemCount() == 0) return null;
            CharSequence t = c.getItemAt(0).getText();
            return acharUrl(t != null ? t.toString() : null);
        } catch (Exception e) {
            return null;
        }
    }

    private static void apagar(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) apagar(x);
        f.delete();
    }

    // ---------------------------------------------------------------- 1) achar o jogo

    private String baixarTexto(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", agente);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        int cod = c.getResponseCode();
        if (cod == 429) throw new Exception("o site está limitando pedidos (429); tente de novo em alguns minutos");
        if (cod >= 400) throw new Exception("o site respondeu " + cod);
        return new String(Biblioteca.ler(c.getInputStream()), StandardCharsets.UTF_8);
    }

    private void resolver() {
        final String url = acharUrl(campo.getText().toString().trim());
        if (url == null) {
            estado.setText("Endereço inválido. Ele deve começar com https://");
            return;
        }
        abrir.setEnabled(false);
        estado.setText("Procurando o jogo na página…");
        new Thread(() -> {
            String jogo = url, erro = null;
            try {
                String html = baixarTexto(url);
                Log.d(TAG, "url: página " + html.length() + " chars, og:image " + html.contains("og:image"));
                // <meta property="og:image" content="..."> (atributos em qualquer ordem)
                Matcher meta = META.matcher(html);
                while (meta.find()) {
                    String prop = null, conteudo = null;
                    Matcher a = ATRIB.matcher(meta.group());
                    while (a.find()) {
                        String k = a.group(1).toLowerCase(Locale.ROOT);
                        if (k.equals("property") || k.equals("name")) prop = a.group(2).toLowerCase(Locale.ROOT);
                        else if (k.equals("content")) conteudo = Html.fromHtml(a.group(2)).toString();
                    }
                    if (prop == null || conteudo == null) continue;
                    if (prop.equals("og:title") && titulo.isEmpty()) titulo = conteudo;
                    if ((prop.equals("og:image") || prop.equals("twitter:image")) && capaUrl == null) capaUrl = conteudo;
                }
                if (titulo.isEmpty()) {
                    Matcher t = TITLE.matcher(html);
                    if (t.find()) titulo = Html.fromHtml(t.group(1)).toString().trim();
                }
                String host = Uri.parse(url).getHost();
                if (host != null && host.endsWith("itch.io")) {
                    // o iframe vem escapado dentro de data-iframe="&lt;iframe ... src=&quot;...&quot;"
                    Matcher m = ITCH_IFRAME.matcher(html.replace("&quot;", "\"").replace("&amp;", "&"));
                    if (m.find()) {
                        jogo = m.group(1);
                        if (jogo.startsWith("//")) jogo = "https:" + jogo;
                    } else {
                        erro = "Não achei um jogo de navegador nesta página do itch.io. O jogo pode ser só para download.";
                    }
                    titulo = titulo.replaceAll("\\s+by\\s+.*$", "").trim();
                }
            } catch (Exception e) {
                erro = "Não consegui abrir a página: " + e.getMessage();
            }
            final String j = jogo, er = erro;
            Log.d(TAG, "url: título '" + titulo + "' capa " + capaUrl);
            ui.post(() -> {
                abrir.setEnabled(true);
                if (er != null) estado.setText(er);
                else comecarGravacao(j);
            });
        }).start();
    }

    // ---------------------------------------------------------------- 2) gravar enquanto joga

    private void comecarGravacao(String jogo) {
        Uri u = Uri.parse(jogo);
        String path = u.getPath() == null || u.getPath().isEmpty() ? "/" : u.getPath();
        int k = path.lastIndexOf('/');
        basePath = path.substring(0, k + 1);
        String nomePagina = path.substring(k + 1);
        pagina = nomePagina.isEmpty() ? "index.html" : nomePagina;
        host = u.getHost();
        base = u.getScheme() + "://" + u.getAuthority() + basePath;
        Log.d(TAG, "url: jogo " + jogo + " base " + base);

        painel.setVisibility(View.GONE);
        barra.setVisibility(View.VISIBLE);
        web.setVisibility(View.VISIBLE);
        atualizarContador();
        Toast.makeText(this, "Jogue um pouco (passe da tela de título) para o app pegar todos os arquivos. Depois toque em Concluir.",
                Toast.LENGTH_LONG).show();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return gravar(r);
            }
        });
        web.loadUrl(jogo);
        web.requestFocus();
    }

    private void atualizarContador() {
        ui.post(() -> contador.setText("Gravando: " + gravados.size() + " arquivos · "
                + String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
                + (externos.isEmpty() ? "" : " · " + externos.size() + " de fora")));
    }

    /** Relativo à pasta do jogo, ou null se o endereço é de fora dela. */
    private String relativo(Uri u) {
        if (host == null || !host.equalsIgnoreCase(u.getHost())) return null;
        String p = u.getPath();
        if (p == null || !p.startsWith(basePath)) return null;
        String rel = p.substring(basePath.length());
        if (rel.isEmpty() || rel.endsWith("/")) rel += "index.html";
        if (rel.contains("..")) return null;
        return rel;
    }

    private WebResourceResponse gravar(WebResourceRequest r) {
        Uri u = r.getUrl();
        String rel = relativo(u);
        String esquema = u.getScheme();
        if (rel == null || !"GET".equalsIgnoreCase(r.getMethod())) {
            if (("http".equals(esquema) || "https".equals(esquema)) && rel == null) {
                externos.add(u.getHost() + u.getPath());
                atualizarContador();
            }
            return null;   // deixa a WebView buscar normalmente (não entra no .web)
        }
        Object trava = travas.computeIfAbsent(rel, x -> new Object());
        synchronized (trava) {
            try {
                File f = gravados.get(rel);
                String tipo = tipo(rel);
                if (f == null) {
                    f = baixarPara(u.toString(), rel, r.getRequestHeaders());
                    if (f == null) {
                        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null,
                                new ByteArrayInputStream(new byte[0]));
                    }
                }
                Map<String, String> cab = new HashMap<>();
                cab.put("Access-Control-Allow-Origin", "*");
                String cs = tipo.startsWith("text/") || tipo.endsWith("javascript") || tipo.endsWith("json") ? "utf-8" : null;
                return new WebResourceResponse(tipo, cs, 200, "OK", cab, new FileInputStream(f));
            } catch (Exception e) {
                Log.w(TAG, "url: falha em " + rel, e);
                return null;
            }
        }
    }

    /** Baixa um arquivo da pasta do jogo para a gravação. Devolve null se o servidor deu erro. */
    private File baixarPara(String url, String rel, Map<String, String> cabecalhos) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (cabecalhos != null) {
            for (Map.Entry<String, String> h : cabecalhos.entrySet()) {
                if (!h.getKey().equalsIgnoreCase("Accept-Encoding")) c.setRequestProperty(h.getKey(), h.getValue());
            }
        }
        c.setRequestProperty("User-Agent", agente);
        if (cabecalhos == null) c.setRequestProperty("Referer", base);
        // pedidos do jogo podem ser grandes; os do "completar" são palpites e não podem travar
        c.setConnectTimeout(cabecalhos == null ? 8000 : 15000);
        c.setReadTimeout(cabecalhos == null ? 15000 : 60000);
        int cod = c.getResponseCode();
        if (cod >= 400) {
            Log.d(TAG, "url: " + cod + " " + rel);
            return null;
        }
        File f = new File(pastaGravacao, rel);
        File pai = f.getParentFile();
        if (pai != null) pai.mkdirs();
        long n = 0;
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int k;
            while ((k = in.read(buf)) != -1) { out.write(buf, 0, k); n += k; }
        }
        gravados.put(rel, f);
        bytes += n;
        if (!completando) atualizarContador();
        return f;
    }

    private static final Pattern REF = Pattern.compile(
            "[\"'`(]([^\"'`()\\s<>{}|]+?\\.(?:png|jpe?g|webp|gif|svg|ogg|oga|mp3|wav|m4a|aac|json|js|mjs|css|wasm|pck|data|bin|ttf|otf|woff2?|fnt|atlas|txt|xml|glb|gltf|mp4|webm|unityweb|webmanifest)(?:\\.(?:gz|br))?)(?:[?#][^\"'`)]*)?[\"'`)]",
            Pattern.CASE_INSENSITIVE);

    /**
     * Completa a gravação: procura nos arquivos de texto já gravados (html, js, json, css) nomes de
     * arquivos que o jogo ainda não pediu (fases e sons carregados mais tarde) e baixa os que existirem.
     */
    private void completar() {
        final java.util.Set<String> vistos = ConcurrentHashMap.newKeySet();
        vistos.addAll(gravados.keySet());
        List<String> textos = new ArrayList<>(gravados.keySet());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            for (int rodada = 0; rodada < 4 && !textos.isEmpty(); rodada++) {
                // candidatos: nomes de arquivo citados nos textos gravados, relativos à pasta do texto ou à raiz
                List<String> candidatos = new ArrayList<>();
                for (String rel : textos) {
                    String low = rel.toLowerCase(Locale.ROOT);
                    if (!(low.endsWith(".html") || low.endsWith(".htm") || low.endsWith(".js") || low.endsWith(".json")
                            || low.endsWith(".css") || low.endsWith(".mjs"))) continue;
                    File f = gravados.get(rel);
                    if (f == null || f.length() > 30 * 1024 * 1024) continue;
                    String texto;
                    try {
                        texto = new String(Biblioteca.ler(new FileInputStream(f)), StandardCharsets.UTF_8);
                    } catch (Exception e) {
                        continue;
                    }
                    int k = rel.lastIndexOf('/');
                    String dir = k >= 0 ? rel.substring(0, k + 1) : "";
                    Matcher m = REF.matcher(texto);
                    while (m.find()) {
                        String ref = m.group(1);
                        if (ref.contains("://") || ref.startsWith("//") || ref.startsWith("data:")) continue;
                        String[] cs = ref.startsWith("/") ? new String[]{normalizar(ref.substring(1))}
                                : new String[]{normalizar(dir + ref), normalizar(ref)};
                        for (String c : cs) if (c != null && vistos.add(c)) candidatos.add(c);
                    }
                }
                if (candidatos.size() > 3000) candidatos = candidatos.subList(0, 3000);
                final int total = candidatos.size();
                final java.util.concurrent.atomic.AtomicInteger feitos = new java.util.concurrent.atomic.AtomicInteger();
                final List<String> novos = java.util.Collections.synchronizedList(new ArrayList<>());
                List<java.util.concurrent.Future<?>> fs = new ArrayList<>();
                for (final String c : candidatos) {
                    fs.add(pool.submit(() -> {
                        try {
                            if (baixarPara(base + Uri.encode(c, "/"), c, null) != null) {
                                Log.d(TAG, "url: completado " + c);
                                novos.add(c);
                            }
                        } catch (Exception ignorado) { }
                        int n = feitos.incrementAndGet();
                        if (n % 5 == 0 || n == total) {
                            ui.post(() -> contador.setText("Completando: " + n + "/" + total + " nomes testados · "
                                    + gravados.size() + " arquivos"));
                        }
                    }));
                }
                for (java.util.concurrent.Future<?> f : fs) {
                    try { f.get(); } catch (Exception ignorado) { }
                }
                textos = new ArrayList<>(novos);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Resolve "a/./b/../c" e recusa caminhos que saem da pasta do jogo. */
    private static String normalizar(String p) {
        java.util.ArrayDeque<String> partes = new java.util.ArrayDeque<>();
        for (String x : p.split("/")) {
            if (x.isEmpty() || x.equals(".")) continue;
            if (x.equals("..")) {
                if (partes.isEmpty()) return null;
                partes.removeLast();
            } else {
                partes.addLast(x);
            }
        }
        return partes.isEmpty() ? null : String.join("/", partes);
    }

    private static String tipo(String nome) {
        String n = nome.toLowerCase(Locale.ROOT);
        if (n.endsWith(".gz") || n.endsWith(".br")) n = n.substring(0, n.length() - 3);
        if (n.endsWith(".js") || n.endsWith(".mjs")) return "application/javascript";
        if (n.endsWith(".wasm")) return "application/wasm";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html";
        int k = n.lastIndexOf('.');
        String m = k >= 0 ? MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(k + 1)) : null;
        return m != null ? m : "application/octet-stream";
    }

    // ---------------------------------------------------------------- 3) empacotar

    private void concluir() {
        if (!gravados.containsKey(pagina) && !gravados.containsKey("index.html")) {
            Toast.makeText(this, "A página do jogo ainda não foi gravada. Espere carregar.", Toast.LENGTH_LONG).show();
            return;
        }
        web.onPause();
        final EditText nome = new EditText(this);
        nome.setSingleLine(true);
        nome.setTextColor(Ui.TEXTO);
        String sugestao = titulo.isEmpty() ? "Jogo web" : titulo;
        String h = Uri.parse(campo.getText().toString().trim()).getHost();
        if (h != null && h.endsWith("itch.io")) sugestao += " [itch.io]";
        nome.setText(Controles.arquivoSeguro(sugestao));
        LinearLayout box = new LinearLayout(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, p / 2, p, 0);
        box.addView(nome, new LinearLayout.LayoutParams(-1, -2));
        Ui.dialogo(this).setTitle("Nome do jogo").setView(box)
                .setPositiveButton("Próximo", (d, w) -> escolherDestino(Controles.arquivoSeguro(nome.getText().toString())))
                .setNegativeButton("Voltar a jogar", (d, w) -> web.onResume()).show();
    }

    private void escolherDestino(final String nome) {
        if (nome.isEmpty()) { concluir(); return; }
        final List<Prefs.Pasta> ps = Prefs.pastas(this);
        List<String> op = new ArrayList<>();
        for (Prefs.Pasta pa : ps) op.add(pa.caminho);
        op.add("Outra pasta…");
        Ui.dialogo(this).setTitle("Onde salvar o .web?").setItems(op.toArray(new String[0]), (d, w) -> {
            if (w < ps.size()) empacotar(nome, ps.get(w).caminho);
            else escolherPasta(c -> empacotar(nome, c));
        }).setOnCancelListener(d -> web.onResume()).show();
    }

    private void empacotar(final String nome, final String pasta) {
        contador.setText("Completando arquivos que faltam…");
        new Thread(() -> {
            String erro = null;
            File destino = null;
            try {
                completando = true;
                completar();
                ui.post(() -> contador.setText("Criando o .web (" + gravados.size() + " arquivos)…"));
                File dir = new File(pasta);
                dir.mkdirs();
                destino = new File(dir, nome + ".web");
                for (int i = 2; destino.exists(); i++) destino = new File(dir, nome + " (" + i + ").web");
                File tmp = new File(dir, destino.getName() + ".tmp");
                try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
                    byte[] buf = new byte[1 << 16];
                    for (Map.Entry<String, File> e : gravados.entrySet()) {
                        z.putNextEntry(new ZipEntry(e.getKey()));
                        try (InputStream in = new FileInputStream(e.getValue())) {
                            int k;
                            while ((k = in.read(buf)) != -1) z.write(buf, 0, k);
                        }
                        z.closeEntry();
                    }
                    if (!gravados.containsKey("index.html") && !pagina.equals("index.html")) {
                        // garante a entrada pelo nome padrão: index.html redireciona para a página do jogo
                        z.putNextEntry(new ZipEntry("index.html"));
                        z.write(("<!DOCTYPE html><meta charset=utf-8><script>location.replace('" + pagina + "')</script>")
                                .getBytes(StandardCharsets.UTF_8));
                        z.closeEntry();
                    }
                }
                if (!tmp.renameTo(destino)) throw new Exception("não consegui gravar " + destino);
                String base = destino.getName().substring(0, destino.getName().length() - 4);
                if (capaUrl != null) baixarCapa(capaUrl, new File(dir, base + ".png"));
                if (!dentroDaBiblioteca(destino)) {
                    List<String> l = Prefs.jogosAvulsos(this);
                    if (!l.contains(destino.getPath())) l.add(destino.getPath());
                    Prefs.setJogosAvulsos(this, l);
                }
                Log.d(TAG, "url: criado " + destino + " (" + gravados.size() + " arquivos)");
            } catch (Exception e) {
                Log.w(TAG, "url: falha ao empacotar", e);
                erro = e.toString();
            }
            final String er = erro;
            final File fim = destino;
            ui.post(() -> {
                if (er != null) {
                    Toast.makeText(this, "Erro: " + er, Toast.LENGTH_LONG).show();
                    atualizarContador();
                } else {
                    Toast.makeText(this, "Pronto: " + fim.getName(), Toast.LENGTH_LONG).show();
                    finish();
                }
            });
        }).start();
    }

    private void baixarCapa(String url, File destino) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", agente);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            int cod = c.getResponseCode();
            byte[] img = Biblioteca.ler(c.getInputStream());
            Bitmap b = BitmapFactory.decodeByteArray(img, 0, img.length);
            Log.d(TAG, "url: capa " + cod + " " + img.length + " bytes, " + (b == null ? "imagem inválida" : b.getWidth() + "x" + b.getHeight()));
            if (b != null) Biblioteca.gravarPng(b, destino, 512);
        } catch (Exception e) {
            Log.w(TAG, "url: capa não baixada", e);
        }
    }

    /** O arquivo já aparece por uma pasta da biblioteca? (a pasta, ou uma subpasta se "subpastas" estiver ligado) */
    private boolean dentroDaBiblioteca(File f) {
        String pai = f.getParentFile().getAbsolutePath();
        for (Prefs.Pasta p : Prefs.pastas(this)) {
            String raiz = new File(p.caminho).getAbsolutePath();
            if (pai.equals(raiz)) return true;
            if (p.subpastas && pai.startsWith(raiz + "/")) return true;
        }
        return false;
    }
}

package br.minilab.miniweb;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.brotli.dec.BrotliInputStream;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * miniWEB: abre um jogo web empacotado num arquivo .web (um .zip renomeado) ou um jogo Flash (.swf, ou .web
 * com um .swf dentro e sem index.html), que roda no Ruffle (emulador de Flash em WebAssembly, embutido no APK).
 * O jogo é servido numa origem https falsa (sem servidor), os botões do portátil viram um controle na API
 * Gamepad (ou teclas, pelo perfil), o analógico pode mover um cursor de mouse, e o save do jogo
 * (localStorage + IndexedDB) é copiado para um arquivo .sav.json.
 */
public class PlayerActivity extends Activity {
    private static final String TAG = "miniWEB";
    private static final String DOMINIO = ".miniweb.local";
    private static final String BOOT = "/__miniweb/boot.html";
    private static final String FLASH = "__miniweb/flash.html";
    private static final String RUFFLE = "/__miniweb/ruffle/";
    private static final long INTERVALO_SAVE = 60_000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView web;
    private LinearLayout aviso;
    private TextView avisoTexto;
    private Button avisoBotao;

    // estado do jogo aberto
    private volatile ZipFile zip;
    private volatile String host;
    private volatile String raiz = "";       // prefixo dentro do zip onde está o index.html
    private volatile String pagina = "index.html";
    private volatile String nomeJogo;        // nome do arquivo sem .web/.swf
    private volatile String chave;           // identidade do jogo (save, config, capa): ver Ident
    private volatile String caminhoJogo;     // caminho real do jogo (null se veio só por content://)
    private volatile File pastaSwf;          // jogo Flash solto: pasta de onde saem o .swf e os arquivos ao lado
    private volatile String urlSwf;          // jogo Flash: endereço do .swf na origem falsa (null = jogo HTML5)
    private volatile File arquivoSave;
    private volatile boolean jogoRodando = false;
    private long tempoDesde = 0;      // tempo de jogo: início do trecho que está contando (0 = parado)
    private String chaveTempo;
    /** Origem → {arquivo de save, chave}: um save que chega atrasado vai para o jogo certo, mesmo após trocar de jogo. */
    private final Map<String, String[]> destinoSave = new java.util.concurrent.ConcurrentHashMap<>();
    private Intent pendente;                 // intent esperando permissão de arquivos

    // configuração resolvida (miniweb.json → config do jogo → perfil)
    private volatile boolean usarGamepad = true;
    private final Map<Integer, Integer> teclado = new HashMap<>();

    // cursor no analógico (jogos de mouse, como quase todo jogo Flash)
    private volatile boolean cursorAtivo = false;
    private View cursor;
    private float cx = -1, cy = -1;
    private boolean cursorPressionado = false;
    private long cursorDesde = 0, ultimoQuadro = 0;
    private final Runnable moverCursor = this::moverCursor;
    private final Runnable esconderCursor = () -> { if (cursor != null && !cursorPressionado) cursor.setVisibility(View.GONE); };
    private boolean hatCima, hatBaixo, hatEsq, hatDir, gatilhoClique, movendo;
    /** tecla do teclado enviada ao jogo → fontes que a seguram (botão do Android ou direção do HAT) */
    private final Map<Integer, java.util.Set<Integer>> teclasSeguras = new HashMap<>();

    // controle virtual (mapeamento "standard" da API Gamepad)
    private final float[] btnTecla = new float[17];
    private final float[] btnEixo = new float[17];
    private final float[] eixos = new float[4];
    private volatile boolean conectado = false;
    private boolean avisouConexao = false;

    // saída
    private boolean saindo = false;
    private boolean daBiblioteca = false;     // aberto pela biblioteca (senão: Cocoon, ES-DE, gerenciador de arquivos)
    private final Runnable sairAgora = this::fechar;
    private final Runnable avisoSalvando = () -> Toast.makeText(this, "Salvando…", Toast.LENGTH_SHORT).show();

    // menu de pausa
    private FrameLayout menu;
    private android.widget.ImageView fundoPausa;   // foto do jogo atrás do menu (o WebView some enquanto pausa)
    private TextView menuTitulo;
    private Button menuPrimeiro;
    private boolean pausado = false;
    private android.graphics.Bitmap fotoPausa;
    private final Runnable selectStart = () -> {
        if (btnTecla[8] > 0 && btnTecla[9] > 0) sair();
    };
    private final Runnable salvarPeriodico = new Runnable() {
        @Override
        public void run() {
            exportarSave();
            ui.postDelayed(this, INTERVALO_SAVE);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            w.getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        FrameLayout tela = new FrameLayout(this);
        tela.setBackgroundColor(Color.BLACK);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        configurarWeb();
        tela.addView(web, new FrameLayout.LayoutParams(-1, -1));

        aviso = new LinearLayout(this);
        aviso.setOrientation(LinearLayout.VERTICAL);
        aviso.setGravity(Gravity.CENTER);
        aviso.setPadding(48, 48, 48, 48);
        aviso.setBackgroundColor(Ui.FUNDO);
        avisoTexto = new TextView(this);
        avisoTexto.setTextColor(Color.WHITE);
        avisoTexto.setTextSize(18);
        avisoTexto.setGravity(Gravity.CENTER);
        aviso.addView(avisoTexto);
        avisoBotao = Ui.botao(this, "", true);
        avisoBotao.setVisibility(View.GONE);
        aviso.addView(avisoBotao);
        tela.addView(aviso, new FrameLayout.LayoutParams(-1, -1));
        fundoPausa = new android.widget.ImageView(this);
        fundoPausa.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        fundoPausa.setVisibility(View.GONE);
        tela.addView(fundoPausa, new FrameLayout.LayoutParams(-1, -1));
        cursor = new SetaCursor(this);
        cursor.setVisibility(View.GONE);
        int lc = Ui.dp(this, 26);
        tela.addView(cursor, new FrameLayout.LayoutParams(lc, lc));
        menu = construirMenu();
        tela.addView(menu, new FrameLayout.LayoutParams(-1, -1));
        setContentView(tela);

        abrir(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        exportarSave();
        if (pausado) {
            pausado = false;
            menu.setVisibility(View.GONE);
            web.setVisibility(View.VISIBLE);
            fundoPausa.setVisibility(View.GONE);
            web.onResume();
            web.evaluateJavascript("window.__miniwebResume&&window.__miniwebResume()", null);
        }
        setIntent(i);
        abrir(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!pausado) web.onResume();
        telaCheia();
        comecarTempo();
        ui.removeCallbacks(salvarPeriodico);
        ui.postDelayed(salvarPeriodico, INTERVALO_SAVE);
        if (pendente != null && Prefs.podeLerArquivos()) {
            Intent i = pendente;
            pendente = null;
            abrir(i);
        }
    }

    @Override
    protected void onPause() {
        pararTempo();
        ui.removeCallbacks(salvarPeriodico);
        soltarTeclas();
        exportarSave();
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        web.destroy();
        fecharZip();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean foco) {
        super.onWindowFocusChanged(foco);
        if (foco) telaCheia();
        else if (web != null) soltarTeclas();
    }

    @SuppressWarnings("deprecation")
    private void telaCheia() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    /** Sai salvando: pede o save ao jogo e fecha quando ele responder (ou em 2,5 s). */
    private void sair() {
        if (saindo) return;
        saindo = true;
        pararTempo();
        if (!jogoRodando) {
            fechar();
            return;
        }
        if (pausado) {   // a WebView precisa rodar JS (visível, sem freio de página oculta) para responder ao save
            web.setVisibility(View.VISIBLE);
            web.onResume();
        }
        ui.postDelayed(avisoSalvando, 600);   // só avisa se o save demorar
        exportarSave();
        ui.postDelayed(sairAgora, 2500);
    }

    /**
     * Fecha o player. Aberto de fora (Cocoon, ES-DE), também sai da lista de recentes: assim o launcher
     * não encontra o miniWEB "já aberto" e não pergunta se deve fechá-lo na próxima vez.
     */
    private void fechar() {
        ui.removeCallbacks(avisoSalvando);
        if (daBiblioteca) finish();
        else finishAndRemoveTask();
    }

    // ---------------------------------------------------------------- menu de pausa

    private FrameLayout construirMenu() {
        FrameLayout m = new FrameLayout(this);
        m.setBackgroundColor(Color.argb(215, 12, 10, 20));
        m.setClickable(true);
        m.setFocusable(false);   // clicável vira focável sozinho (API 26+); o foco deve ir só para os botões
        m.setVisibility(View.GONE);
        LinearLayout caixa = new LinearLayout(this);
        caixa.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        caixa.setPadding(p, p, p, p);
        android.graphics.drawable.GradientDrawable fundo = new android.graphics.drawable.GradientDrawable();
        fundo.setColor(Ui.FUNDO);
        fundo.setCornerRadius(Ui.dp(this, 20));
        caixa.setBackground(fundo);
        TextView pausa = Ui.texto(this, "PAUSA", 13, Ui.DESTAQUE);
        pausa.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        pausa.setLetterSpacing(0.12f);
        caixa.addView(pausa);
        menuTitulo = Ui.titulo(this, "");
        menuTitulo.setSingleLine(true);
        menuTitulo.setEllipsize(android.text.TextUtils.TruncateAt.END);
        menuTitulo.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 14));
        caixa.addView(menuTitulo);
        menuPrimeiro = item(caixa, "Continuar", true, this::fecharMenu);
        item(caixa, "Salvar agora", false, () -> {
            exportarSave();
            Toast.makeText(this, "Jogo salvo", Toast.LENGTH_SHORT).show();
        });
        item(caixa, "Usar esta tela como capa", false, this::usarFotoComoCapa);
        item(caixa, "Recarregar o jogo", false, () -> {
            exportarSave();
            fecharMenu();
            ui.postDelayed(() -> { if (web != null) web.reload(); }, 600);
        });
        item(caixa, "Sair", false, this::sair);
        TextView dica = Ui.texto(this, "Voltar ou B: continuar o jogo", 12, Ui.TEXTO2);
        dica.setGravity(Gravity.CENTER);
        dica.setPadding(0, Ui.dp(this, 10), 0, 0);
        caixa.addView(dica);
        ScrollView rolagem = new ScrollView(this);
        rolagem.setFocusable(false);
        rolagem.addView(caixa);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 340), -2, Gravity.CENTER);
        m.addView(rolagem, lp);
        return m;
    }

    private Button item(LinearLayout caixa, String texto, boolean principal, Runnable acao) {
        Button b = Ui.botao(this, texto, principal);
        b.setOnClickListener(v -> acao.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(this, 8);
        caixa.addView(b, lp);
        return b;
    }

    /** Fotografa a tela (para "Usar como capa"), solta os botões do jogo e mostra o menu. */
    private void abrirMenu() {
        if (pausado || saindo) return;
        if (!jogoRodando) {
            sair();
            return;
        }
        pausado = true;
        pararTempo();
        soltarCursor();
        soltarTeclas();
        cursor.setVisibility(View.GONE);
        java.util.Arrays.fill(btnTecla, 0f);
        java.util.Arrays.fill(btnEixo, 0f);
        java.util.Arrays.fill(eixos, 0f);
        fotoPausa = null;
        Runnable mostrar = () -> {
            if (!pausado) return;
            menuTitulo.setText(nomeJogo == null ? "" : nomeJogo);
            // o jogo parado não precisa ser redesenhado a cada quadro do menu: a foto fica no lugar do WebView
            if (fotoPausa != null) {
                fundoPausa.setImageBitmap(fotoPausa);
                fundoPausa.setVisibility(View.VISIBLE);
            }
            web.setVisibility(View.INVISIBLE);
            menu.setVisibility(View.VISIBLE);
            menu.setAlpha(0f);
            menu.animate().alpha(1f).setDuration(120).start();
            web.evaluateJavascript("window.__miniwebPause&&window.__miniwebPause()", null);
            // jogo Flash: o Ruffle pausa por dentro; WebView.onPause() com o WebGL dele vivo trava o desenho do app
            if (urlSwf == null) web.onPause();
            menuPrimeiro.requestFocus();
        };
        View d = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 26 && d.getWidth() > 0 && d.getHeight() > 0) {
            final android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(d.getWidth(), d.getHeight(),
                    android.graphics.Bitmap.Config.ARGB_8888);
            try {
                android.view.PixelCopy.request(getWindow(), bm, r -> {
                    if (r == android.view.PixelCopy.SUCCESS) fotoPausa = bm;
                    mostrar.run();
                }, ui);
                return;
            } catch (Exception e) {
                Log.w(TAG, "pausa: foto falhou", e);
            }
        }
        mostrar.run();
    }

    private boolean dentroDoMenu(View v) {
        if (v == menu) return false;
        for (View x = v; x != null; x = x.getParent() instanceof View ? (View) x.getParent() : null) {
            if (x == menu) return true;
        }
        return false;
    }

    private void fecharMenu() {
        if (!pausado) return;
        pausado = false;
        comecarTempo();
        menu.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        fundoPausa.setVisibility(View.GONE);
        fundoPausa.setImageBitmap(null);
        web.onResume();
        web.evaluateJavascript("window.__miniwebResume&&window.__miniwebResume()", null);
        web.requestFocus();
        telaCheia();
    }

    private void usarFotoComoCapa() {
        final android.graphics.Bitmap bm = fotoPausa;
        if (bm == null) {
            Toast.makeText(this, "Não consegui fotografar esta tela", Toast.LENGTH_SHORT).show();
            return;
        }
        final String k = chave, caminho = caminhoJogo;
        new Thread(() -> {
            boolean ok = guardarFoto(bm, Biblioteca.capaEscolhida(this, k), 512, false);
            if (ok && caminho != null) Biblioteca.esquecerCapa(this, new File(caminho));
            ui.post(() -> Toast.makeText(this, ok ? "Capa atualizada" : "A tela está vazia; tente em outro momento",
                    Toast.LENGTH_SHORT).show());
        }).start();
    }

    // ---------------------------------------------------------------- abrir o .web

    private void mostrar(String texto) {
        avisoTexto.setText(texto);
        avisoBotao.setVisibility(View.GONE);
        aviso.setVisibility(View.VISIBLE);
    }

    private void abrir(Intent i) {
        pararTempo();
        jogoRodando = false;
        final Uri uri = i != null ? i.getData() : null;
        String p = null;
        if (i != null) {
            p = i.getStringExtra("path");
            if (p == null) p = i.getStringExtra("ROM");
            daBiblioteca = i.getBooleanExtra("daBiblioteca", false);
        }
        if (uri == null && p == null) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        final String caminho = p != null ? p : ("file".equals(uri.getScheme()) ? uri.getPath() : null);
        mostrar("Carregando...");
        final Intent original = i;
        new Thread(() -> {
            try {
                File arquivo = localizar(uri, caminho);
                prepararJogo(arquivo);
                ui.post(this::carregarPagina);
            } catch (SecurityException | IOException e) {
                Log.w(TAG, "falha ao abrir", e);
                if (caminho != null && !Prefs.podeLerArquivos()) {
                    ui.post(() -> pedirPermissao(original));
                } else {
                    ui.post(() -> mostrar("Não consegui abrir o jogo.\n\n" + e));
                }
            } catch (Exception e) {
                Log.e(TAG, "erro", e);
                ui.post(() -> mostrar("Erro ao abrir o jogo.\n\n" + e));
            }
        }).start();
    }

    private void pedirPermissao(Intent i) {
        pendente = i;
        avisoTexto.setText("O launcher só mandou o caminho do arquivo.\n"
                + "Permita que o miniWEB leia arquivos para abrir o jogo.");
        avisoBotao.setText("Permitir acesso aos arquivos");
        avisoBotao.setVisibility(View.VISIBLE);
        avisoBotao.setOnClickListener(v -> {
            Intent s = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            try {
                startActivity(s);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        });
        aviso.setVisibility(View.VISIBLE);
    }

    private static String nomeDoCaminho(String s) {
        int k = s.lastIndexOf('/');
        return k >= 0 ? s.substring(k + 1) : s;
    }

    private void definirNome(String nome, String caminho) {
        nomeJogo = Ident.nomeBase(nome);
        caminhoJogo = caminho;
    }

    /**
     * Devolve o arquivo a abrir. Se o caminho real pode ser lido, usa direto (sem cópia);
     * senão copia o content:// para o cache do app (mantendo só o jogo atual).
     */
    private File localizar(Uri uri, String caminho) throws IOException {
        if (caminho != null) {
            File f = new File(caminho);
            if (f.isFile() && f.canRead()) {
                definirNome(f.getName(), f.getAbsolutePath());
                return f;
            }
        }
        if (uri == null || "file".equals(uri.getScheme())) {
            throw new IOException("sem acesso a " + caminho);
        }
        String nome = null;
        long tamanho = -1;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int a = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int t = c.getColumnIndex(OpenableColumns.SIZE);
                if (a >= 0) nome = c.getString(a);
                if (t >= 0 && !c.isNull(t)) tamanho = c.getLong(t);
            }
        } catch (Exception ignorado) {
        }
        InputStream in;
        try {
            in = getContentResolver().openInputStream(uri);
        } catch (SecurityException e) {
            throw new IOException("sem acesso a " + uri, e);
        }
        if (in == null) throw new IOException("sem acesso a " + uri);
        if (nome == null) nome = caminho != null ? nomeDoCaminho(caminho) : uri.getLastPathSegment();
        if (nome == null) nome = "jogo.web";
        nome = nome.replace('/', '_');
        if (!Biblioteca.ehJogo(nome)) nome += ".web";
        definirNome(nome, caminho);

        // a cópia mantém o nome original (a identidade do jogo usa o nome para herdar dados)
        File raizCache = new File(getCacheDir(), "jogos");
        File pasta = new File(raizCache, Integer.toHexString(nome.hashCode()));
        pasta.mkdirs();
        File destino = new File(pasta, nome);
        File[] velhos = raizCache.listFiles();
        if (velhos != null) for (File v : velhos) if (!v.equals(pasta)) apagarTudo(v);

        if (destino.exists() && tamanho > 0 && destino.length() == tamanho) {
            in.close();
            return destino;
        }
        fecharZip();
        File tmp = new File(pasta, "copia.tmp");
        try (InputStream src = in; OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = src.read(buf)) != -1) out.write(buf, 0, n);
        }
        if (!tmp.renameTo(destino)) throw new IOException("não consegui gravar o cache");
        return destino;
    }

    private static void apagarTudo(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) apagarTudo(x);
        f.delete();
    }

    private boolean temJogo() {
        return zip != null || pastaSwf != null;
    }

    private void fecharZip() {
        ZipFile z = zip;
        zip = null;
        if (z != null) try { z.close(); } catch (IOException ignorado) { }
    }

    /** Abre o jogo (zip ou .swf), acha a página inicial e resolve a identidade e a configuração. */
    private void prepararJogo(File arquivo) throws IOException {
        fecharZip();
        pastaSwf = null;
        urlSwf = null;
        chave = Ident.chave(this, arquivo);
        host = "g" + Integer.toHexString(chave.hashCode()) + DOMINIO;
        Log.d(TAG, "jogo: " + nomeJogo + " chave=" + chave);
        if (Ident.ehSwf(arquivo)) {
            raiz = "";
            pagina = FLASH;
            urlSwf = "/" + Uri.encode(arquivo.getName());
            pastaSwf = arquivo.getParentFile();
            arquivoSave = Prefs.arquivoSave(this, caminhoJogo, nomeJogo, chave);
            resolverConfig(null);
            registrarDestino();
            return;
        }
        ZipFile z = new ZipFile(arquivo);
        String melhor = null;
        int prof = Integer.MAX_VALUE;
        String algumHtml = null, swf = null;
        int profSwf = Integer.MAX_VALUE;
        Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory()) continue;
            String n = e.getName();
            if (n.startsWith("__MACOSX/")) continue;
            String base = nomeDoCaminho(n).toLowerCase(Locale.ROOT);
            int d = n.length() - n.replace("/", "").length();
            if (base.equals("index.html") && d < prof) {
                prof = d;
                melhor = n;
            }
            if (algumHtml == null && (base.endsWith(".html") || base.endsWith(".htm"))) algumHtml = n;
            if (base.endsWith(".swf") && d < profSwf) { profSwf = d; swf = n; }
        }
        if (melhor == null) melhor = algumHtml;
        if (melhor == null && swf != null) {
            // .web com um jogo Flash dentro: a página é gerada pelo app e o .swf roda no Ruffle
            int k = swf.lastIndexOf('/');
            raiz = k >= 0 ? swf.substring(0, k + 1) : "";
            pagina = FLASH;
            urlSwf = "/" + Uri.encode(swf.substring(k + 1));
            zip = z;
            arquivoSave = Prefs.arquivoSave(this, caminhoJogo, nomeJogo, chave);
            resolverConfig(z);
            registrarDestino();
            return;
        }
        if (melhor == null) {
            z.close();
            throw new IOException("o .web não tem index.html nem .swf");
        }
        int k = melhor.lastIndexOf('/');
        raiz = k >= 0 ? melhor.substring(0, k + 1) : "";
        pagina = k >= 0 ? melhor.substring(k + 1) : melhor;
        zip = z;
        arquivoSave = Prefs.arquivoSave(this, caminhoJogo, nomeJogo, chave);
        resolverConfig(z);
        registrarDestino();
    }

    private void registrarDestino() {
        if (host != null && arquivoSave != null) destinoSave.put(host, new String[]{arquivoSave.getPath(), chave});
    }

    /**
     * Teclas padrão de jogos Flash (quase todos usam setas, espaço e mouse). O A fica livre para o clique do cursor.
     * O miniweb.json e o perfil escolhido sobrepõem estas.
     */
    private static final String[][] TECLAS_FLASH = {{"DPAD_UP", "ArrowUp"}, {"DPAD_DOWN", "ArrowDown"},
            {"DPAD_LEFT", "ArrowLeft"}, {"DPAD_RIGHT", "ArrowRight"}, {"B", "Space"}, {"X", "Z"}, {"Y", "X"},
            {"START", "Enter"}, {"L1", "Shift"}, {"R1", "Control"}};

    /** Ordem: (Flash: teclas padrão) → miniweb.json do jogo → configurações do jogo no app → perfil. */
    private void resolverConfig(ZipFile z) {
        boolean gp = true;
        String orient = "";
        boolean flash = urlSwf != null;
        Boolean cur = null;
        Map<Integer, Integer> mapa = new HashMap<>();
        if (flash) {
            JSONObject t = new JSONObject();
            try { for (String[] par : TECLAS_FLASH) t.put(par[0], par[1]); } catch (Exception ignorado) { }
            juntarTeclado(mapa, t);
        }
        ZipEntry e = z != null ? z.getEntry(raiz + "miniweb.json") : null;
        if (e != null) {
            try (InputStream in = z.getInputStream(e)) {
                JSONObject o = new JSONObject(new String(lerTudo(in), StandardCharsets.UTF_8));
                gp = o.optBoolean("gamepad", true);
                orient = o.optString("orientacao", "");
                if (o.has("cursor")) cur = o.optBoolean("cursor");
                juntarTeclado(mapa, o.optJSONObject("teclado"));
            } catch (Exception ex) {
                Log.w(TAG, "miniweb.json inválido", ex);
            }
        }
        Controles.ConfigJogo cj = Controles.lerConfig(this, chave);
        if (cj.gamepad != null) gp = cj.gamepad;
        if (cj.cursor != null) cur = cj.cursor;
        cursorAtivo = cur != null ? cur : flash;
        if (cj.orientacao != null) orient = cj.orientacao;
        String perfil = cj.perfil != null ? cj.perfil : Controles.perfilPadrao(this);
        if (!perfil.isEmpty()) juntarTeclado(mapa, Controles.lerPerfil(this, perfil));
        Log.d(TAG, "config: gamepad=" + gp + " orientacao=" + orient + " perfil=" + perfil + " teclas=" + mapa.size()
                + " flash=" + flash + " cursor=" + cursorAtivo);

        synchronized (teclado) {
            teclado.clear();
            teclado.putAll(mapa);
        }
        usarGamepad = gp;
        final String o = orient;
        ui.post(() -> {
            if (o.equals("paisagem")) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            else if (o.equals("retrato")) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            else setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        });
    }

    private static void juntarTeclado(Map<Integer, Integer> mapa, JSONObject t) {
        if (t == null) return;
        Iterator<String> it = t.keys();
        while (it.hasNext()) {
            String botao = it.next();
            int origem = codigoBotao(botao);
            int destino = codigoTecla(t.optString(botao));
            if (origem == KeyEvent.KEYCODE_UNKNOWN) continue;
            if (destino == KeyEvent.KEYCODE_UNKNOWN) mapa.remove(origem);
            else mapa.put(origem, destino);
        }
    }

    private static int codigoBotao(String nome) {
        String n = nome.toUpperCase(Locale.ROOT);
        if (n.startsWith("DPAD_")) return KeyEvent.keyCodeFromString("KEYCODE_" + n);
        return KeyEvent.keyCodeFromString("KEYCODE_BUTTON_" + n);   // A, B, X, Y, L1, R1, START...
    }

    private static int codigoTecla(String nome) {
        String n = nome.trim();
        switch (n) {
            case "": return KeyEvent.KEYCODE_UNKNOWN;
            case "ArrowUp": return KeyEvent.KEYCODE_DPAD_UP;
            case "ArrowDown": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "ArrowLeft": return KeyEvent.KEYCODE_DPAD_LEFT;
            case "ArrowRight": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case " ": case "Space": return KeyEvent.KEYCODE_SPACE;
            case "Enter": return KeyEvent.KEYCODE_ENTER;
            case "Escape": return KeyEvent.KEYCODE_ESCAPE;
            case "Shift": return KeyEvent.KEYCODE_SHIFT_LEFT;
            case "Control": return KeyEvent.KEYCODE_CTRL_LEFT;
            case "Alt": return KeyEvent.KEYCODE_ALT_LEFT;
            case "Tab": return KeyEvent.KEYCODE_TAB;
            case "Backspace": return KeyEvent.KEYCODE_DEL;
            default: return KeyEvent.keyCodeFromString("KEYCODE_" + n.toUpperCase(Locale.ROOT));
        }
    }

    private void carregarPagina() {
        cursorPressionado = false;
        cx = cy = -1;
        cursor.setVisibility(View.GONE);
        conectado = algumControle();
        avisouConexao = false;
        saindo = false;
        aviso.setVisibility(View.GONE);
        web.clearHistory();
        // a página de boot restaura o save (se houver) e depois abre o jogo
        web.loadUrl("https://" + host + BOOT);
        web.requestFocus();
    }

    private String urlPagina() {
        return "/" + Uri.encode(pagina, "/");
    }

    private static boolean algumControle() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            int s = d.getSources();
            if ((s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- WebView

    private void configurarWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        // o app tem internet (só para "Adicionar por URL"); o jogo continua offline
        s.setBlockNetworkLoads(true);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.addJavascriptInterface(new Ponte(), "MiniWebPad");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d(TAG, "js: " + m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest r) {
                r.deny();
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return servir(r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !(host != null && host.equals(r.getUrl().getHost()));
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (url != null && url.endsWith(BOOT)) return;
                jogoRodando = true;
                comecarTempo();
                avisouConexao = false;
                ui.removeCallbacks(tirarFoto);
                if (chave != null && !Biblioteca.fotoDaTela(PlayerActivity.this, chave).isFile()) {
                    ui.postDelayed(tirarFoto, 8000);
                }
                if (conectado) avisarConexao();
            }
        });
    }

    private static WebResourceResponse resposta(String tipo, int cod, String motivo, Map<String, String> cab, InputStream in) {
        String cs = tipo.startsWith("text/") || tipo.endsWith("javascript") || tipo.endsWith("json") ? "utf-8" : null;
        return new WebResourceResponse(tipo, cs, cod, motivo, cab, in);
    }

    private WebResourceResponse servir(Uri url) {
        ZipFile z = zip;
        File pasta = pastaSwf;
        String h = host;
        if ((z == null && pasta == null) || h == null || !h.equals(url.getHost())) return null;   // outros endereços seguem normais
        Map<String, String> cab = new HashMap<>();
        cab.put("Access-Control-Allow-Origin", "*");
        cab.put("Cache-Control", "no-store");
        // isolamento de origem: libera SharedArrayBuffer (Godot 4, Emscripten com threads)
        cab.put("Cross-Origin-Opener-Policy", "same-origin");
        cab.put("Cross-Origin-Embedder-Policy", "require-corp");
        cab.put("Cross-Origin-Resource-Policy", "same-origin");
        String caminho = url.getPath();
        if (BOOT.equals(caminho)) {
            String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>miniWEB</title></head>"
                    + "<body style=\"background:#000\"><script>" + JS_BOOT + "</script></body></html>";
            return resposta("text/html", 200, "OK", cab, new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        }
        if (caminho != null && caminho.startsWith(RUFFLE)) return servirRuffle(caminho.substring(RUFFLE.length()), cab);
        if (caminho == null || caminho.isEmpty() || caminho.equals("/")) caminho = "/" + pagina;
        if (urlSwf != null && caminho.equals("/" + FLASH)) {
            byte[] html = injetar(paginaFlash(urlSwf)).getBytes(StandardCharsets.UTF_8);
            return resposta("text/html", 200, "OK", cab, new ByteArrayInputStream(html));
        }
        if (caminho.endsWith("/")) caminho += "index.html";
        if (z == null) return servirDaPasta(pasta, caminho.substring(1), cab);
        String nome = raiz + caminho.substring(1);
        try {
            ZipEntry e = z.getEntry(nome);
            String compressao = null;
            String nomeTipo = nome;
            String baixo = nome.toLowerCase(Locale.ROOT);
            if (e != null && !e.isDirectory() && (baixo.endsWith(".gz") || baixo.endsWith(".br"))) {
                compressao = baixo.substring(baixo.length() - 2);
                nomeTipo = nome.substring(0, nome.length() - 3);
            } else if (e == null) {
                // pediram x.js mas o zip só tem x.js.gz / x.js.br
                ZipEntry gz = z.getEntry(nome + ".gz");
                ZipEntry br = gz == null ? z.getEntry(nome + ".br") : null;
                if (gz != null) { e = gz; compressao = "gz"; }
                else if (br != null) { e = br; compressao = "br"; }
            }
            if (e == null || e.isDirectory()) {
                return resposta("text/plain", 404, "Not Found", cab, new ByteArrayInputStream(new byte[0]));
            }
            InputStream in = z.getInputStream(e);
            if ("gz".equals(compressao)) in = new GZIPInputStream(in, 1 << 16);
            else if ("br".equals(compressao)) in = new BrotliInputStream(in);
            String tipo = tipoMime(nomeTipo);
            if (tipo.equals("text/html")) {
                byte[] html = lerTudo(in);
                byte[] novo = injetar(new String(html, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                return resposta(tipo, 200, "OK", cab, new ByteArrayInputStream(novo));
            }
            return resposta(tipo, 200, "OK", cab, in);
        } catch (IOException ex) {
            Log.w(TAG, "falha lendo " + nome, ex);
            return resposta("text/plain", 500, "Error", cab, new ByteArrayInputStream(new byte[0]));
        }
    }

    /** Arquivos do Ruffle (assets/ruffle no APK). */
    private WebResourceResponse servirRuffle(String arq, Map<String, String> cab) {
        if (!arq.matches("[A-Za-z0-9._-]+")) return resposta("text/plain", 404, "Not Found", cab, new ByteArrayInputStream(new byte[0]));
        try {
            return resposta(tipoMime(arq), 200, "OK", cab, getAssets().open("ruffle/" + arq));
        } catch (IOException e) {
            Log.w(TAG, "ruffle: falta " + arq);
            return resposta("text/plain", 404, "Not Found", cab, new ByteArrayInputStream(new byte[0]));
        }
    }

    /** Jogo Flash solto: o .swf e os arquivos ao lado dele (jogos que carregam outros .swf, .xml, sons). */
    private WebResourceResponse servirDaPasta(File pasta, String rel, Map<String, String> cab) {
        try {
            File f = new File(pasta, rel);
            String base = pasta.getCanonicalPath() + File.separator;
            if (!f.getCanonicalPath().startsWith(base) || !f.isFile()) {
                Log.d(TAG, "flash: não achei " + rel);
                return resposta("text/plain", 404, "Not Found", cab, new ByteArrayInputStream(new byte[0]));
            }
            return resposta(tipoMime(f.getName()), 200, "OK", cab, new FileInputStream(f));
        } catch (IOException e) {
            return resposta("text/plain", 500, "Error", cab, new ByteArrayInputStream(new byte[0]));
        }
    }

    /** Página que abre o .swf no Ruffle, ocupando a tela toda. */
    private static String paginaFlash(String swf) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,user-scalable=no\">"
                + "<title>miniWEB</title><style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}"
                + "ruffle-player,ruffle-object{display:block;width:100vw;height:100vh}</style>"
                + "<script>window.RufflePlayer=window.RufflePlayer||{};window.RufflePlayer.config={"
                + "publicPath:'" + RUFFLE + "',autoplay:'on',unmuteOverlay:'hidden',splashScreen:false,"
                + "letterbox:'on',contextMenu:'off',showSwfDownload:false,warnOnUnsupportedContent:false,"
                + "openUrlMode:'deny',allowFullscreen:false,polyfills:false,backgroundColor:'#000000',logLevel:'warn',"
                // o Ruffle cai para qualidade baixa em celular; portáteis de jogo dão conta da alta
                + "quality:'high'};</script>"
                + "<script src=\"" + RUFFLE + "ruffle.js\"></script></head><body><script>"
                + "(function(){var p=window.RufflePlayer.newest().createPlayer();document.body.appendChild(p);"
                // sem o aviso de "aceleração de hardware" (aparece em GPU por software e tem link para fora)
                + "try{var st=document.createElement('style');st.textContent='#hardware-acceleration-modal{display:none!important}';"
                + "p.shadowRoot.appendChild(st);}catch(e){}"
                // sem o teclado virtual do Ruffle: o clique do cursor (toque sintético) abria o teclado do Android, que
                // então tomava o Voltar e o direcional do jogo
                + "try{var vk=p.shadowRoot.getElementById('virtual-keyboard');if(vk){vk.setAttribute('inputmode','none');"
                + "vk.focus=function(){};vk.addEventListener('focus',function(){vk.blur();p.focus();});}}catch(e){}"
                + "var r=p.ruffle?p.ruffle():p;"
                // pausa do próprio Ruffle (para áudio e quadros por dentro); segurar o requestAnimationFrame com
                // WebGL vivo trava o desenho do app
                + "function ch(m){try{if(r[m])r[m]();else if(p[m])p[m]();}catch(e){console.log('miniweb: '+m+' '+e);}}"
                + "window.__miniwebPause=function(){ch('pause');};window.__miniwebResume=function(){ch('play');};"
                + "Promise.resolve(r.load({url:'" + swf + "'})).then(function(){p.focus();})"
                + ".catch(function(e){console.log('miniweb: ruffle '+e);});"
                + "document.addEventListener('pointerdown',function(){p.focus();},true);})();"
                + "</script></body></html>";
    }

    private static byte[] lerTudo(InputStream in) throws IOException {
        try (InputStream src = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 15];
            int n;
            while ((n = src.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static final Map<String, String> MIME = new HashMap<>();
    static {
        String[][] t = {
                {"html", "text/html"}, {"htm", "text/html"}, {"js", "application/javascript"},
                {"mjs", "application/javascript"}, {"css", "text/css"}, {"json", "application/json"},
                {"wasm", "application/wasm"}, {"png", "image/png"}, {"jpg", "image/jpeg"},
                {"jpeg", "image/jpeg"}, {"gif", "image/gif"}, {"webp", "image/webp"},
                {"svg", "image/svg+xml"}, {"ico", "image/x-icon"}, {"ogg", "audio/ogg"},
                {"oga", "audio/ogg"}, {"mp3", "audio/mpeg"}, {"wav", "audio/wav"}, {"m4a", "audio/mp4"},
                {"aac", "audio/aac"}, {"flac", "audio/flac"}, {"mp4", "video/mp4"}, {"webm", "video/webm"},
                {"ttf", "font/ttf"}, {"otf", "font/otf"}, {"woff", "font/woff"}, {"woff2", "font/woff2"},
                {"txt", "text/plain"}, {"xml", "application/xml"}, {"fnt", "text/plain"},
                {"atlas", "text/plain"}, {"pck", "application/octet-stream"},
                {"data", "application/octet-stream"}, {"bin", "application/octet-stream"},
                {"unityweb", "application/octet-stream"},
        };
        for (String[] p : t) MIME.put(p[0], p[1]);
    }

    private static String tipoMime(String nome) {
        int k = nome.lastIndexOf('.');
        String ext = k >= 0 ? nome.substring(k + 1).toLowerCase(Locale.ROOT) : "";
        String m = MIME.get(ext);
        return m != null ? m : "application/octet-stream";
    }

    private static final Pattern HEAD = Pattern.compile("<head[^>]*>", Pattern.CASE_INSENSITIVE);

    private String injetar(String html) {
        String tag = "<script>" + JS_COMUM + SHIM + JS_PAUSA + JS_EXPORT + "</script>";
        Matcher m = HEAD.matcher(html);
        if (m.find()) return html.substring(0, m.end()) + tag + html.substring(m.end());
        return tag + html;
    }

    /** Troca navigator.getGamepads por um controle alimentado pelo app (botões do portátil). */
    /**
     * Pausa de verdade para o menu: suspende todo AudioContext (WebAudio, usado por quase todo motor),
     * pausa &lt;audio&gt;/&lt;video&gt; (inclusive os criados com new Audio()) e segura o requestAnimationFrame,
     * que move o laço da maioria dos jogos. Na volta, tudo retoma de onde parou.
     */
    private static final String JS_PAUSA =
            "(function(){if(window.__miniwebPause)return;var ctxs=[],midias=new Set(),parado=false,fila=[];"
            + "['AudioContext','webkitAudioContext'].forEach(function(n){var O=window[n];if(!O)return;"
            + "var W=function(a,b){var c=arguments.length?new O(a,b):new O();ctxs.push(c);"
            + "if(parado&&c.suspend)c.suspend();return c;};W.prototype=O.prototype;"
            + "try{Object.setPrototypeOf(W,O);}catch(e){}window[n]=W;});"
            + "if(window.HTMLMediaElement){var play=HTMLMediaElement.prototype.play;"
            + "HTMLMediaElement.prototype.play=function(){midias.add(this);if(parado){this.__mw=1;return Promise.resolve();}"
            + "return play.apply(this,arguments);};}"
            + "var raf=window.requestAnimationFrame&&window.requestAnimationFrame.bind(window);"
            + "if(raf)window.requestAnimationFrame=function(cb){return raf(function(t){if(parado)fila.push(cb);else cb(t);});};"
            + "window.__miniwebPause=function(){if(parado)return;parado=true;"
            + "ctxs.forEach(function(c){if(c.state==='running'){c.__mw=1;c.suspend();}});"
            + "document.querySelectorAll('audio,video').forEach(function(m){midias.add(m);});"
            + "midias.forEach(function(m){if(!m.paused){m.__mw=1;m.pause();}});};"
            + "window.__miniwebResume=function(){if(!parado)return;parado=false;"
            + "ctxs.forEach(function(c){if(c.__mw){c.__mw=0;c.resume();}});"
            + "midias.forEach(function(m){if(m.__mw){m.__mw=0;var p=m.play();if(p&&p.catch)p.catch(function(){});}});"
            + "var f=fila;fila=[];f.forEach(function(cb){raf(cb);});};})();";

    private static final String SHIM =
            "(function(){if(window.__miniweb)return;window.__miniweb=1;var N=window.MiniWebPad;if(!N)return;"
            + "var orig=navigator.getGamepads?navigator.getGamepads.bind(navigator):null;"
            + "var bt=[];for(var i=0;i<17;i++)bt.push({pressed:false,touched:false,value:0});"
            + "var pad={id:'Xbox 360 Controller (miniWEB STANDARD GAMEPAD Vendor: 045e Product: 028e)',index:0,"
            + "connected:true,mapping:'standard',timestamp:0,axes:[0,0,0,0],buttons:bt,vibrationActuator:null,hapticActuators:[]};"
            + "function upd(){var s=String(N.state()).split('|'),b=s[0].split(','),a=s[1].split(',');"
            + "for(var i=0;i<17;i++){var v=+b[i]||0;bt[i].value=v;bt[i].pressed=v>0.5;bt[i].touched=v>0;}"
            + "for(var j=0;j<4;j++)pad.axes[j]=+a[j]||0;pad.timestamp=performance.now();}"
            + "function gp(){if(!N.connected())return orig?orig():[null,null,null,null];upd();return [pad,null,null,null];}"
            + "try{Object.defineProperty(navigator,'getGamepads',{value:gp,configurable:true,writable:true});}catch(e){navigator.getGamepads=gp;}"
            + "window.__miniwebConnect=function(){if(!N.connected())return;upd();var ev=new Event('gamepadconnected');"
            + "try{Object.defineProperty(ev,'gamepad',{value:pad});}catch(e){}window.dispatchEvent(ev);};})();";

    /**
     * Codificação JSON de valores do IndexedDB (clone estruturado): ArrayBuffer, TypedArray,
     * DataView, Date, undefined, NaN/Infinity e objetos que já tenham a chave __mw.
     */
    private static final String JS_COMUM =
            "window.__mwEnc=window.__mwEnc||(function(){"
            + "function b64(u){var s='',C=0x8000;for(var i=0;i<u.length;i+=C)s+=String.fromCharCode.apply(null,u.subarray(i,i+C));return btoa(s);}"
            + "function unb64(s){var t=atob(s),u=new Uint8Array(t.length);for(var i=0;i<t.length;i++)u[i]=t.charCodeAt(i);return u;}"
            + "function enc(v){if(v===undefined)return {__mw:'u'};if(v===null)return null;var t=typeof v;"
            + "if(t==='number'){return isFinite(v)?v:{__mw:'n',v:String(v)};}if(t!=='object')return v;"
            + "if(v instanceof Date)return {__mw:'d',v:v.getTime()};"
            + "if(v instanceof ArrayBuffer)return {__mw:'ab',d:b64(new Uint8Array(v))};"
            + "if(v instanceof DataView)return {__mw:'dv',d:b64(new Uint8Array(v.buffer,v.byteOffset,v.byteLength))};"
            + "if(ArrayBuffer.isView(v))return {__mw:'ta',t:v.constructor.name,d:b64(new Uint8Array(v.buffer,v.byteOffset,v.byteLength))};"
            + "if(Array.isArray(v))return v.map(enc);"
            + "if(typeof Blob!=='undefined'&&v instanceof Blob)return {__mw:'u'};"
            + "var o={};for(var k in v)if(Object.prototype.hasOwnProperty.call(v,k))o[k]=enc(v[k]);"
            + "return ('__mw' in o)?{__mw:'obj',v:o}:o;}"
            + "function dec(v){if(v===null||typeof v!=='object')return v;if(Array.isArray(v))return v.map(dec);"
            + "var m=v.__mw;if(m==='u')return undefined;if(m==='n')return Number(v.v);if(m==='d')return new Date(v.v);"
            + "if(m==='ab')return unb64(v.d).buffer;if(m==='dv')return new DataView(unb64(v.d).buffer);"
            + "if(m==='ta'){var u=unb64(v.d),C=window[v.t]||Uint8Array;return new C(u.buffer,0,u.byteLength/(C.BYTES_PER_ELEMENT||1));}"
            + "var src=m==='obj'?v.v:v,o={};for(var k in src)o[k]=dec(src[k]);return o;}"
            + "function req(r){return new Promise(function(ok,err){r.onsuccess=function(){ok(r.result)};r.onerror=function(){err(r.error)};});}"
            + "function nomes(){return indexedDB.databases?indexedDB.databases().then(function(l){return l.map(function(d){return d.name}).filter(Boolean)}):Promise.resolve([]);}"
            + "return {enc:enc,dec:dec,req:req,nomes:nomes};})();";

    /** Exporta localStorage + IndexedDB e entrega ao app (MiniWebPad.writeSave). */
    private static final String JS_EXPORT =
            "window.__miniwebExport=window.__miniwebExport||function(){var N=window.MiniWebPad,E=window.__mwEnc;if(!N)return;"
            + "function dump(nome){return new Promise(function(ok,err){var r=indexedDB.open(nome);"
            + "r.onupgradeneeded=function(){r.transaction.abort();};r.onerror=function(){err(r.error)};"
            + "r.onsuccess=function(){var db=r.result,out={name:nome,version:db.version,stores:[]};"
            + "var ns=[].slice.call(db.objectStoreNames).sort();if(!ns.length){db.close();return ok(out);}"
            + "var tx=db.transaction(ns,'readonly');ns.forEach(function(n){var os=tx.objectStore(n);"
            + "var st={name:n,keyPath:os.keyPath,autoIncrement:os.autoIncrement,indexes:[],recs:[]};"
            + "[].slice.call(os.indexNames).sort().forEach(function(i){var ix=os.index(i);"
            + "st.indexes.push({name:i,keyPath:ix.keyPath,unique:ix.unique,multiEntry:ix.multiEntry});});"
            + "out.stores.push(st);var c=os.openCursor();c.onsuccess=function(){var k=c.result;"
            + "if(k){st.recs.push({k:E.enc(k.primaryKey),v:E.enc(k.value)});k.continue();}};});"
            + "tx.oncomplete=function(){db.close();ok(out)};tx.onerror=function(){db.close();err(tx.error)};};});}"
            + "var ls={};try{Object.keys(localStorage).sort().forEach(function(k){ls[k]=localStorage.getItem(k);});}catch(e){}"
            + "E.nomes().then(function(l){l.sort();return Promise.all(l.map(function(n){return dump(n).catch(function(e){console.log('miniweb: idb '+n+' '+e);return null;});}));})"
            + ".then(function(dbs){dbs=dbs.filter(Boolean);"
            + "var reais=Object.keys(ls).filter(function(k){return !/^GDJS-internal-player-uuid$/.test(k);});"
            + "if(!reais.length&&!dbs.length){N.writeSave(location.host,'');return;}"
            + "N.writeSave(location.host,JSON.stringify({miniweb:1,ls:ls,idb:dbs}));})"
            + ".catch(function(e){console.log('miniweb: export '+e);N.writeSave(location.host,'');});};";

    /** Página de boot: limpa (se pedido), restaura o save do arquivo (se for mais novo) e abre o jogo. */
    private static final String JS_BOOT = JS_COMUM
            + "(function(){var N=window.MiniWebPad,E=window.__mwEnc;"
            + "function vai(){location.replace(N.page());}"
            + "function apagar(n){return new Promise(function(ok){var r=indexedDB.deleteDatabase(n);r.onsuccess=r.onerror=r.onblocked=function(){ok()};});}"
            + "function limparTudo(){try{localStorage.clear();}catch(e){}return E.nomes().then(function(l){return Promise.all(l.map(apagar));});}"
            + "function criar(d){return new Promise(function(ok,err){var r=indexedDB.open(d.name,d.version||1);"
            + "r.onupgradeneeded=function(){var db=r.result;d.stores.forEach(function(s){"
            + "var os=db.createObjectStore(s.name,s.keyPath===null?{autoIncrement:!!s.autoIncrement}:{keyPath:s.keyPath,autoIncrement:!!s.autoIncrement});"
            + "s.indexes.forEach(function(i){os.createIndex(i.name,i.keyPath,{unique:i.unique,multiEntry:i.multiEntry});});});};"
            + "r.onerror=function(){err(r.error)};r.onsuccess=function(){var db=r.result;var ns=d.stores.map(function(s){return s.name});"
            + "if(!ns.length){db.close();return ok();}var tx=db.transaction(ns,'readwrite');"
            + "d.stores.forEach(function(s){var os=tx.objectStore(s.name);s.recs.forEach(function(x){"
            + "if(s.keyPath===null)os.put(E.dec(x.v),E.dec(x.k));else os.put(E.dec(x.v));});});"
            + "tx.oncomplete=function(){db.close();ok()};tx.onerror=function(){db.close();err(tx.error)};};});}"
            + "var p=Promise.resolve();"
            + "try{if(N.clearFirst())p=p.then(limparTudo);"
            + "var s=N.readSave();if(s){var o=JSON.parse(s);p=p.then(limparTudo).then(function(){"
            + "Object.keys(o.ls||{}).forEach(function(k){localStorage.setItem(k,o.ls[k]);});"
            + "return Promise.all((o.idb||[]).map(criar));}).then(function(){N.restored();});}}"
            + "catch(e){console.log('miniweb: boot '+e);}"
            + "p.catch(function(e){console.log('miniweb: restore '+e);}).then(vai);})();";

    // ---------------------------------------------------------------- foto da tela (capa automática)

    private final Runnable tirarFoto = this::tirarFoto;

    private void tirarFoto() {
        if (Build.VERSION.SDK_INT < 26 || !jogoRodando || saindo || !hasWindowFocus() || pausado) return;
        if (cursor.getVisibility() == View.VISIBLE) {
            // o cursor não pode sair na capa: some por um instante
            cursor.setVisibility(View.GONE);
            ui.postDelayed(() -> { fotografar(); ui.postDelayed(this::mostrarCursor, 100); }, 80);
            return;
        }
        fotografar();
    }

    private void fotografar() {
        final String nome = chave;
        View d = getWindow().getDecorView();
        if (d.getWidth() == 0 || d.getHeight() == 0) return;
        final android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(d.getWidth(), d.getHeight(),
                android.graphics.Bitmap.Config.ARGB_8888);
        try {
            android.view.PixelCopy.request(getWindow(), bm, r -> {
                if (r != android.view.PixelCopy.SUCCESS) {
                    Log.d(TAG, "foto: falhou (" + r + ")");
                    return;
                }
                new Thread(() -> guardarFoto(bm, Biblioteca.fotoDaTela(this, nome), 640, true)).start();
            }, ui);
        } catch (Exception e) {
            Log.w(TAG, "foto: erro", e);
        }
    }

    /** Corta as bordas pretas (jogo com tarja) e grava; com {@code exigirDetalhe}, recusa imagem lisa. */
    private boolean guardarFoto(android.graphics.Bitmap bm, File destino, int lado, boolean exigirDetalhe) {
        int w = bm.getWidth(), h = bm.getHeight();
        int[] px = new int[w * h];
        bm.getPixels(px, 0, w, 0, 0, w, h);
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int c = px[y * w + x];
                int lum = ((c >> 16) & 0xff) + ((c >> 8) & 0xff) + (c & 0xff);
                if (lum > 48) {
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    if (y < y0) y0 = y;
                    if (y > y1) y1 = y;
                }
            }
        }
        if (x1 - x0 < w / 5 || y1 - y0 < h / 5) {
            Log.d(TAG, "foto: tela vazia/preta, ignorada");
            return false;
        }
        // imagem lisa (uma cor só) não serve de capa
        int ref = px[((y0 + y1) / 2) * w + (x0 + x1) / 2], diferentes = 0;
        for (int i = 0; i < px.length; i += 97) if (Math.abs((px[i] & 0xff) - (ref & 0xff)) > 24) diferentes++;
        if (exigirDetalhe && diferentes < px.length / 97 / 20) {
            Log.d(TAG, "foto: tela lisa, ignorada");
            return false;
        }
        try {
            android.graphics.Bitmap corte = android.graphics.Bitmap.createBitmap(bm, x0, y0, x1 - x0 + 1, y1 - y0 + 1);
            Biblioteca.gravarPng(corte, destino, lado);
            Log.d(TAG, "foto: gravada " + destino);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "foto: falha ao gravar", e);
            return false;
        }
    }

    // ---------------------------------------------------------------- save

    private void exportarSave() {
        if (!jogoRodando || web == null) return;
        web.evaluateJavascript("window.__miniwebExport&&window.__miniwebExport()", null);
    }

    private static String sha1(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format(Locale.ROOT, "%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private String chaveHash() {
        return "savehash:" + chave;
    }

    private class Ponte {
        @JavascriptInterface
        public boolean connected() {
            return conectado && usarGamepad;
        }

        @JavascriptInterface
        public String state() {
            StringBuilder sb = new StringBuilder(160);
            for (int i = 0; i < 17; i++) {
                if (i > 0) sb.append(',');
                float v = Math.max(btnTecla[i], btnEixo[i]);
                sb.append(v == 0f ? "0" : v == 1f ? "1" : String.valueOf(v));
            }
            sb.append('|');
            for (int j = 0; j < 4; j++) {
                if (j > 0) sb.append(',');
                sb.append(eixos[j]);
            }
            return sb.toString();
        }

        @JavascriptInterface
        public String page() {
            return urlPagina();
        }

        /** Pedido de "Apagar save" vindo da biblioteca: limpa o armazenamento do jogo. */
        @JavascriptInterface
        public boolean clearFirst() {
            String k = "limpar:" + chave;
            boolean v = Prefs.sp(PlayerActivity.this).getBoolean(k, false);
            if (v) {
                Prefs.sp(PlayerActivity.this).edit().remove(k).remove(chaveHash()).apply();
                Log.d(TAG, "save: armazenamento limpo a pedido");
            }
            return v;
        }

        /**
         * Conteúdo do arquivo de save, só se ele for diferente do último que este aparelho gravou
         * (ou seja, veio de outro lugar ou de outra versão). Senão o armazenamento da WebView já está certo.
         */
        @JavascriptInterface
        public String readSave() {
            File f = arquivoSave;
            if (f == null || !f.isFile()) return "";
            try {
                byte[] b = lerTudo(new FileInputStream(f));
                String h = sha1(b);
                if (h.equals(Prefs.sp(PlayerActivity.this).getString(chaveHash(), ""))) {
                    Log.d(TAG, "save: arquivo igual ao último gravado, nada a restaurar");
                    return "";
                }
                Log.d(TAG, "save: restaurando " + f + " (" + b.length + " bytes)");
                return new String(b, StandardCharsets.UTF_8);
            } catch (Exception e) {
                Log.w(TAG, "save: falha lendo " + f, e);
                return "";
            }
        }

        @JavascriptInterface
        public void restored() {
            File f = arquivoSave;
            try {
                if (f != null) Prefs.sp(PlayerActivity.this).edit()
                        .putString(chaveHash(), sha1(lerTudo(new FileInputStream(f)))).apply();
            } catch (Exception ignorado) { }
            ui.post(() -> Toast.makeText(PlayerActivity.this, "Save restaurado", Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void writeSave(String origem, String json) {
            try {
                String[] d = origem != null ? destinoSave.get(origem) : null;
                File f = d != null ? new File(d[0]) : null;
                String marca = d != null ? "savehash:" + d[1] : null;
                if (d == null) Log.w(TAG, "save: origem desconhecida " + origem + ", ignorado");
                if (json != null && !json.isEmpty() && f != null) {
                    byte[] b = json.getBytes(StandardCharsets.UTF_8);
                    String h = sha1(b);
                    if (!h.equals(Prefs.sp(PlayerActivity.this).getString(marca, "")) || !f.isFile()) {
                        Prefs.gravarAtomico(f, json);
                        Prefs.sp(PlayerActivity.this).edit().putString(marca, h).apply();
                        Log.d(TAG, "save: gravado " + f + " (" + b.length + " bytes)");
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "save: falha gravando", e);
            } finally {
                if (saindo) {
                    ui.removeCallbacks(sairAgora);
                    ui.post(sairAgora);
                }
            }
        }
    }

    private void avisarConexao() {
        if (avisouConexao || !usarGamepad || !jogoRodando) return;
        avisouConexao = true;
        web.evaluateJavascript("window.__miniwebConnect&&window.__miniwebConnect()", null);
    }

    // ---------------------------------------------------------------- controle

    private static int indiceBotao(int codigo) {
        switch (codigo) {
            case KeyEvent.KEYCODE_BUTTON_A: return 0;
            case KeyEvent.KEYCODE_BUTTON_B: return 1;
            case KeyEvent.KEYCODE_BUTTON_X: return 2;
            case KeyEvent.KEYCODE_BUTTON_Y: return 3;
            case KeyEvent.KEYCODE_BUTTON_L1: return 4;
            case KeyEvent.KEYCODE_BUTTON_R1: return 5;
            case KeyEvent.KEYCODE_BUTTON_L2: return 6;
            case KeyEvent.KEYCODE_BUTTON_R2: return 7;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return 8;
            case KeyEvent.KEYCODE_BUTTON_START: return 9;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return 10;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return 11;
            case KeyEvent.KEYCODE_DPAD_UP: return 12;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 13;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 14;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 15;
            case KeyEvent.KEYCODE_BUTTON_MODE: return 16;
            default: return -1;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int c = e.getKeyCode();
        if (pausado) {
            // menu aberto: o controle navega no menu; B e Voltar retomam o jogo
            if (c == KeyEvent.KEYCODE_BACK || c == KeyEvent.KEYCODE_BUTTON_B || c == KeyEvent.KEYCODE_BUTTON_START) {
                if (e.getAction() == KeyEvent.ACTION_UP && !saindo) fecharMenu();
                return true;
            }
            // depois de um toque na tela o Android fica em "modo toque" e o foco não passa para o menu (fica no
            // WebView, que engoliria o direcional e o A): a 1ª tecla do controle só traz o foco para o menu
            View f = getCurrentFocus();
            if (!dentroDoMenu(f)) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) menuPrimeiro.requestFocusFromTouch();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
        if (c == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (jogoRodando) abrirMenu();
                else sair();
            }
            return true;
        }
        int idx = indiceBotao(c);
        if (idx >= 0 && temJogo()) {
            boolean desce = e.getAction() == KeyEvent.ACTION_DOWN;
            if (e.getRepeatCount() == 0) Log.d(TAG, "botão " + idx + (desce ? " desce" : " sobe"));
            if (e.getAction() != KeyEvent.ACTION_MULTIPLE) btnTecla[idx] = desce ? 1f : 0f;
            if ((idx == 8 || idx == 9) && e.getRepeatCount() == 0) {
                ui.removeCallbacks(selectStart);
                if (btnTecla[8] > 0 && btnTecla[9] > 0) ui.postDelayed(selectStart, 1000);
            }
            if (!conectado) {
                conectado = true;
                avisarConexao();
            }
            Integer tecla;
            synchronized (teclado) {
                tecla = teclado.get(c);
            }
            // cursor: A clica (se o perfil não usa o A), R2 sempre clica
            if (cursorAtivo && e.getRepeatCount() == 0 && e.getAction() != KeyEvent.ACTION_MULTIPLE
                    && ((c == KeyEvent.KEYCODE_BUTTON_A && tecla == null) || c == KeyEvent.KEYCODE_BUTTON_R2)) {
                clicar(desce);
                return true;
            }
            if (tecla != null && e.getAction() != KeyEvent.ACTION_MULTIPLE) {
                if (e.getRepeatCount() == 0) teclaWeb(tecla, desce, c);
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private static float zona(float v) {
        return Math.abs(v) < 0.12f ? 0f : v;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        int s = e.getSource();
        if (pausado) return super.dispatchGenericMotionEvent(e);   // o Android vira analógico/HAT em setas do menu
        if (temJogo() && ((s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD)
                && e.getAction() == MotionEvent.ACTION_MOVE) {
            eixos[0] = zona(e.getAxisValue(MotionEvent.AXIS_X));
            eixos[1] = zona(e.getAxisValue(MotionEvent.AXIS_Y));
            eixos[2] = zona(e.getAxisValue(MotionEvent.AXIS_Z));
            eixos[3] = zona(e.getAxisValue(MotionEvent.AXIS_RZ));
            btnEixo[6] = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
            btnEixo[7] = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
            float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
            btnEixo[12] = hy < -0.5f ? 1f : 0f;
            btnEixo[13] = hy > 0.5f ? 1f : 0f;
            btnEixo[14] = hx < -0.5f ? 1f : 0f;
            btnEixo[15] = hx > 0.5f ? 1f : 0f;
            // direcional que chega como eixo (HAT) também vira tecla, pelo perfil
            hatCima = hatTecla(KeyEvent.KEYCODE_DPAD_UP, btnEixo[12] > 0, hatCima);
            hatBaixo = hatTecla(KeyEvent.KEYCODE_DPAD_DOWN, btnEixo[13] > 0, hatBaixo);
            hatEsq = hatTecla(KeyEvent.KEYCODE_DPAD_LEFT, btnEixo[14] > 0, hatEsq);
            hatDir = hatTecla(KeyEvent.KEYCODE_DPAD_RIGHT, btnEixo[15] > 0, hatDir);
            if (cursorAtivo) {
                boolean g = btnEixo[7] > 0.5f;   // R2 analógico
                if (g != gatilhoClique) { gatilhoClique = g; clicar(g); }
                if (eixoCursorX() != 0 || eixoCursorY() != 0) {
                    mostrarCursor();
                    if (!movendo) { movendo = true; ultimoQuadro = 0; ui.post(moverCursor); }
                }
            }
            if (!conectado) {
                conectado = true;
                avisarConexao();
            }
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    // ---------------------------------------------------------------- tempo de jogo

    private void comecarTempo() {
        if (!jogoRodando || pausado || saindo || tempoDesde != 0 || chave == null) return;
        tempoDesde = android.os.SystemClock.elapsedRealtime();
        chaveTempo = chave;
    }

    private void pararTempo() {
        if (tempoDesde == 0) return;
        Prefs.somarTempo(this, chaveTempo, android.os.SystemClock.elapsedRealtime() - tempoDesde);
        tempoDesde = 0;
    }

    // ---------------------------------------------------------------- direcional (HAT) → tecla

    private boolean hatTecla(int dpad, boolean agora, boolean antes) {
        if (agora == antes) return antes;
        Integer tecla;
        synchronized (teclado) {
            tecla = teclado.get(dpad);
        }
        if (tecla != null) teclaWeb(tecla, agora, 10000 + dpad);   // fonte própria: não se confunde com o botão
        return agora;
    }

    /**
     * Envia uma tecla ao jogo juntando todas as fontes: desce quando a 1ª fonte aperta e só sobe quando a última
     * solta. Assim, direcional que chega como botão e como eixo ao mesmo tempo (ou dois botões na mesma tecla)
     * não deixa tecla presa nem solta antes da hora. Sem repetição: o jogo vê a tecla segurada.
     */
    private void teclaWeb(int tecla, boolean desce, int fonte) {
        java.util.Set<Integer> f = teclasSeguras.get(tecla);
        if (desce) {
            if (f == null) teclasSeguras.put(tecla, f = new java.util.HashSet<>());
            boolean primeira = f.isEmpty();
            f.add(fonte);
            if (primeira) enviarTeclaWeb(tecla, true);
        } else if (f != null && f.remove(fonte) && f.isEmpty()) {
            teclasSeguras.remove(tecla);
            enviarTeclaWeb(tecla, false);
        }
    }

    private void enviarTeclaWeb(int tecla, boolean desce) {
        long t = android.os.SystemClock.uptimeMillis();
        web.dispatchKeyEvent(new KeyEvent(t, t, desce ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, tecla, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
    }

    /** Solta todas as teclas seguradas (pausa, perda de foco): nada fica "andando sozinho" depois. */
    private void soltarTeclas() {
        for (Integer tecla : new java.util.ArrayList<>(teclasSeguras.keySet())) enviarTeclaWeb(tecla, false);
        teclasSeguras.clear();
        hatCima = hatBaixo = hatEsq = hatDir = false;
    }

    // ---------------------------------------------------------------- cursor no analógico

    private float eixoCursorX() { return Math.abs(eixos[0]) >= Math.abs(eixos[2]) ? eixos[0] : eixos[2]; }
    private float eixoCursorY() { return Math.abs(eixos[1]) >= Math.abs(eixos[3]) ? eixos[1] : eixos[3]; }

    private void mostrarCursor() {
        if (!cursorAtivo || pausado || !jogoRodando) return;
        if (cx < 0) { cx = web.getWidth() / 2f; cy = web.getHeight() / 2f; posicionarCursor(); }
        cursor.setVisibility(View.VISIBLE);
        ui.removeCallbacks(esconderCursor);
        ui.postDelayed(esconderCursor, 6000);
    }

    private void posicionarCursor() {
        cursor.setTranslationX(cx);
        cursor.setTranslationY(cy);
    }

    /** Um quadro de movimento: velocidade cresce com o quadrado da inclinação (precisão perto do centro). */
    private void moverCursor() {
        float ax = eixoCursorX(), ay = eixoCursorY();
        if (!cursorAtivo || pausado || (ax == 0 && ay == 0)) { movendo = false; return; }
        long t = android.os.SystemClock.uptimeMillis();
        float dt = ultimoQuadro == 0 ? 0.016f : Math.min(0.05f, (t - ultimoQuadro) / 1000f);
        ultimoQuadro = t;
        float v = Math.max(web.getWidth(), web.getHeight()) * 0.8f;   // inclinação total: atravessa a tela em ~1,2 s
        cx = Math.max(0, Math.min(web.getWidth() - 1, cx + Math.signum(ax) * ax * ax * v * dt));
        cy = Math.max(0, Math.min(web.getHeight() - 1, cy + Math.signum(ay) * ay * ay * v * dt));
        posicionarCursor();
        mostrarCursor();
        enviarMouse(cursorPressionado ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE);
        ui.postDelayed(moverCursor, 16);
    }

    private void clicar(boolean desce) {
        if (!jogoRodando || pausado) return;
        mostrarCursor();
        if (desce == cursorPressionado) return;
        cursorPressionado = desce;
        if (desce) {
            cursorDesde = android.os.SystemClock.uptimeMillis();
            web.requestFocus();
            enviarMouse(MotionEvent.ACTION_DOWN);
        } else {
            enviarMouse(MotionEvent.ACTION_UP);
        }
    }

    /** Solta o botão se estiver apertado (antes de pausar ou trocar de jogo). */
    private void soltarCursor() {
        if (cursorPressionado) {
            cursorPressionado = false;
            enviarMouse(MotionEvent.ACTION_UP);
        }
    }

    /**
     * Move: evento de mouse (o jogo vê o ponteiro passar por cima dos botões). Clique e arrasto: evento de toque,
     * porque o WebView ignora o botão de um mouse sintético (ele espera ACTION_BUTTON_PRESS, que um app não monta).
     */
    private void enviarMouse(int acao) {
        if (cx < 0) return;
        long t = android.os.SystemClock.uptimeMillis();
        boolean hover = acao == MotionEvent.ACTION_HOVER_MOVE;
        MotionEvent.PointerProperties[] pp = {new MotionEvent.PointerProperties()};
        pp[0].id = 0;
        pp[0].toolType = hover ? MotionEvent.TOOL_TYPE_MOUSE : MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords[] pc = {new MotionEvent.PointerCoords()};
        pc[0].x = cx;
        pc[0].y = cy;
        pc[0].pressure = hover ? 0f : 1f;
        pc[0].size = hover ? 0f : 0.05f;
        long desde = hover ? t : cursorDesde;
        MotionEvent ev = MotionEvent.obtain(desde, t, acao, 1, pp, pc, 0, 0, 1f, 1f, 0, 0,
                hover ? InputDevice.SOURCE_MOUSE : InputDevice.SOURCE_TOUCHSCREEN, 0);
        if (hover) web.dispatchGenericMotionEvent(ev);
        else web.dispatchTouchEvent(ev);
        ev.recycle();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        // toque de verdade na tela: o cursor sai de cena
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
                && cursor != null) cursor.setVisibility(View.GONE);
        return super.dispatchTouchEvent(e);
    }

    /** Seta de mouse branca com contorno escuro (a ponta fica no canto superior esquerdo da view). */
    private static final class SetaCursor extends View {
        private final android.graphics.Paint tinta = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path seta = new android.graphics.Path();

        SetaCursor(android.content.Context c) {
            super(c);
            setClickable(false);
            setFocusable(false);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            float k = w / 24f;
            seta.reset();
            seta.moveTo(1 * k, 1 * k);
            seta.lineTo(1 * k, 19 * k);
            seta.lineTo(6 * k, 14.5f * k);
            seta.lineTo(9.5f * k, 22 * k);
            seta.lineTo(12.5f * k, 20.5f * k);
            seta.lineTo(9 * k, 13.5f * k);
            seta.lineTo(15.5f * k, 13.5f * k);
            seta.close();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            tinta.setStyle(android.graphics.Paint.Style.FILL);
            tinta.setColor(Color.WHITE);
            c.drawPath(seta, tinta);
            tinta.setStyle(android.graphics.Paint.Style.STROKE);
            tinta.setStrokeWidth(getWidth() / 16f);
            tinta.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            tinta.setColor(Color.rgb(20, 16, 28));
            c.drawPath(seta, tinta);
        }
    }
}

package br.minilab.miniweb;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Configurações em páginas: categorias → Pastas de jogos, Controles, Saves, Avançadas e Sobre. */
public class ConfigActivity extends Base {
    private LinearLayout lista;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.FUNDO);
        lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        s.setFocusable(false);
        lista.setFocusable(false);
        lista.setDescendantFocusability(LinearLayout.FOCUS_AFTER_DESCENDANTS);
        int p = Ui.dp(this, 16);
        lista.setPadding(p, p, p, p * 2);
        s.addView(lista);
        setContentView(s);
    }

    @Override
    protected void onResume() {
        super.onResume();
        montar();
    }

    private void add(View v) { lista.addView(v); }

    private Button lixeira(View.OnClickListener l) {
        Button b = Ui.icone(this, "🗑", "Remover");
        b.setOnClickListener(l);
        return b;
    }

    /** Qual página mostrar: "" (categorias), "pastas", "controles", "saves", "avancado" ou "sobre". */
    private String pagina() {
        String p = getIntent().getStringExtra("pagina");
        return p == null ? "" : p;
    }

    private void abrir(String pagina) {
        startActivity(new Intent(this, ConfigActivity.class).putExtra("pagina", pagina));
    }

    private void montar() {
        lista.removeAllViews();
        switch (pagina()) {
            case "pastas": pastas(); break;
            case "controles": controles(); break;
            case "saves": saves(); break;
            case "avancado": avancado(); break;
            case "sobre": paginaSobre(); break;
            default: categorias();
        }
        // o D-pad começa no primeiro item clicável
        lista.post(() -> {
            for (int i = 0; i < lista.getChildCount(); i++) {
                if (lista.getChildAt(i).isFocusable()) { lista.getChildAt(i).requestFocus(); break; }
            }
        });
    }

    private void categorias() {
        add(Ui.titulo(this, "Configurações"));
        add(espaco());
        if (!Prefs.podeLerArquivos()) {
            add(Ui.categoria(this, R.drawable.ic_aviso, "Acesso aos arquivos: não permitido", "Toque para permitir", v -> pedirAcessoArquivos()));
        }
        add(Ui.categoria(this, R.drawable.ic_pasta, "Pastas de jogos", "Onde o miniWEB procura os jogos da biblioteca", v -> abrir("pastas")));
        add(Ui.categoria(this, R.drawable.ic_controle, "Controles", "Perfis de botões para jogos que só usam teclado", v -> abrir("controles")));
        add(Ui.categoria(this, R.drawable.ic_save, "Saves", "Onde guardar o progresso dos jogos", v -> abrir("saves")));
        add(Ui.categoria(this, R.drawable.ic_ajustes, "Configurações avançadas", "Caminhos personalizados, capas, backup e assistente", v -> abrir("avancado")));
        add(Ui.categoria(this, R.drawable.ic_info, "Sobre", "Versão, créditos e mais", v -> abrir("sobre")));
    }

    private View espaco() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, Ui.dp(this, 12)));
        return v;
    }

    private void pastas() {
        add(Ui.titulo(this, "Pastas de jogos"));
        add(Ui.texto(this, "Os jogos (.web) destas pastas aparecem na biblioteca. Os arquivos nunca são apagados pelo app.", 13, Ui.TEXTO2));
        add(Ui.secao(this, "Pastas"));
        final List<Prefs.Pasta> ps = Prefs.pastas(this);
        for (int i = 0; i < ps.size(); i++) {
            final int k = i;
            final Prefs.Pasta pa = ps.get(i);
            add(Ui.linha(this, pa.caminho, pa.subpastas ? "Procura nas subpastas (toque para mudar)" : "Só esta pasta (toque para mudar)",
                    lixeira(v -> confirmar("Remover a pasta da biblioteca?", pa.caminho + "\n\nOs arquivos não são apagados.", () -> {
                        ps.remove(k);
                        Prefs.setPastas(this, ps);
                        montar();
                    })),
                    v -> {
                        ps.set(k, new Prefs.Pasta(pa.caminho, !pa.subpastas));
                        Prefs.setPastas(this, ps);
                        montar();
                    }));
        }
        add(Ui.linha(this, "+ Adicionar pasta de jogos", null, null, v -> escolherPasta(c ->
                Ui.dialogo(this).setTitle("Procurar nas subpastas?").setMessage(c)
                        .setPositiveButton("Sim", (x, y) -> { Prefs.adicionarPasta(this, c, true); montar(); })
                        .setNegativeButton("Não", (x, y) -> { Prefs.adicionarPasta(this, c, false); montar(); }).show())));

        add(Ui.secao(this, "Jogos avulsos"));
        final List<String> js = Prefs.jogosAvulsos(this);
        for (int i = 0; i < js.size(); i++) {
            final int k = i;
            final String j = js.get(i);
            add(Ui.linha(this, new java.io.File(j).getName(), j, lixeira(v -> confirmar("Remover o jogo da biblioteca?",
                    j + "\n\nO arquivo não é apagado.", () -> { js.remove(k); Prefs.setJogosAvulsos(this, js); montar(); })), null));
        }
        add(Ui.linha(this, "+ Adicionar jogo (.web)", null, null, v -> escolherJogo(c -> {
            if (!js.contains(c)) js.add(c);
            Prefs.setJogosAvulsos(this, js);
            montar();
        })));
    }

    private void controles() {
        add(Ui.titulo(this, "Controles"));
        add(Ui.texto(this, "Os botões sempre funcionam como um controle (API Gamepad). Um perfil faz os botões também apertarem teclas, para jogos só de teclado.", 13, Ui.TEXTO2));
        add(espaco());
        String pp = Controles.perfilPadrao(this);
        add(Ui.linha(this, "Perfil padrão", pp.isEmpty() ? "Nenhum (só o do jogo)" : pp, null, v -> escolherPerfilPadrao()));
        add(Ui.secao(this, "Perfis"));
        for (final String n : Controles.perfis(this)) {
            add(Ui.linha(this, n, "Toque para editar", lixeira(v -> confirmar("Apagar o perfil?", n, () -> {
                Controles.apagarPerfil(this, n);
                if (n.equals(Controles.perfilPadrao(this))) Controles.setPerfilPadrao(this, "");
                montar();
            })), v -> editarPerfil(n)));
        }
        add(Ui.linha(this, "+ Novo perfil de controle", null, null, v -> editarPerfil(null)));
    }

    private void saves() {
        add(Ui.titulo(this, "Saves"));
        add(Ui.texto(this, "O save do jogo é copiado para <nome>.sav.json ao sair, ao pausar e a cada minuto, e restaurado ao abrir. Savestate não existe em jogo web.", 13, Ui.TEXTO2));
        add(espaco());
        add(Ui.linha(this, "Onde guardar os saves", Prefs.descricaoSave(this), null, v -> escolherSaves()));
    }

    private void avancado() {
        add(Ui.titulo(this, "Configurações avançadas"));
        add(Ui.secao(this, "Caminhos personalizados"));
        String dados = Prefs.pastaDadosEscolhida(this);
        add(Ui.linha(this, "Pasta de dados", (dados.isEmpty() ? "Padrão: " : "Personalizada: ") + Prefs.pastaDados(this).getPath()
                + "\nCapas escolhidas, fotos da tela e, se quiser, os saves", null, v -> escolherDados()));
        add(Ui.linha(this, "Saves", Prefs.descricaoSave(this), null, v -> escolherSaves()));
        add(Ui.secao(this, "Capas"));
        add(Ui.linha(this, "Limpar cache de capas", "As capas são refeitas na próxima vez que a biblioteca abrir", null, v -> {
            java.io.File[] fs = Prefs.pastaCapas(this).listFiles();
            if (fs != null) for (java.io.File f : fs) if (f.getName().matches("[0-9a-f]+_.*")) f.delete();
            android.widget.Toast.makeText(this, "Cache limpo.", android.widget.Toast.LENGTH_SHORT).show();
        }));
        add(Ui.secao(this, "Backup"));
        add(Ui.linha(this, "Exportar configurações e dados", "Copia para " + Backup.pasta().getPath()
                + ": pastas, perfis, ajustes por jogo, capas escolhidas e saves da pasta de dados", null, v -> exportar()));
        add(Ui.linha(this, "Importar configurações e dados", "Restaura o que foi exportado (ex.: depois de reinstalar o app)", null, v -> importar()));
        add(Ui.secao(this, "Geral"));
        add(Ui.linha(this, "Refazer o assistente", "Configuração inicial passo a passo", null, v -> {
            startActivity(new Intent(this, AssistenteActivity.class));
            finishAffinity();
        }));
    }

    private void paginaSobre() {
        add(Ui.titulo(this, "Sobre"));
        add(espaco());
        String data = "";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            data = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT).format(new Date(pi.lastUpdateTime));
        } catch (Exception ignorado) { }
        add(Ui.linha(this, "Versão", versao() + "\nInstalado em " + data, null, null));
        add(Ui.linha(this, "Código-fonte", "github.com/victoriemini/miniWEB · licença MIT", null, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/victoriemini/miniWEB")));
            } catch (Exception ignorado) { }
        }));
        add(Ui.linha(this, "Créditos", "Um projeto miniLAB, de Victor Iemini, feito com Claude Code.\n"
                + "Decodificador Brotli: © Brotli Authors, licença MIT (github.com/google/brotli).\n"
                + "Ícones das configurações: Material Icons (Google), licença Apache 2.0.\n"
                + "Jogos Flash: Ruffle (ruffle.rs), © Ruffle LLC e colaboradores, licença MIT ou Apache 2.0.\n"
                + "Os jogos pertencem aos seus autores.", null, null));
        add(Ui.linha(this, "Como funciona", "Cada jogo é um arquivo .web (um .zip com o index.html) ou um .swf (Flash, que roda no Ruffle). "
                + "O jogo roda na WebView do Android, "
                + "sem internet e sem acesso aos seus arquivos.", null, null));
    }

    private void exportar() {
        new Thread(() -> {
            String msg;
            try {
                msg = "Exportado para " + Backup.exportar(this).getPath();
            } catch (Exception e) {
                msg = "Não consegui exportar: " + e.getMessage();
            }
            final String m = msg;
            runOnUiThread(() -> Ui.dialogo(this).setTitle("Backup").setMessage(m).setPositiveButton("OK", null).show());
        }).start();
    }

    private void importar() {
        if (!Backup.existe()) {
            Ui.dialogo(this).setTitle("Backup").setMessage("Não achei um backup em " + Backup.pasta().getPath())
                    .setPositiveButton("OK", null).show();
            return;
        }
        confirmar("Importar o backup?", "As configurações atuais são substituídas pelas de " + Backup.pasta().getPath()
                + ". Arquivos com o mesmo nome na pasta de dados são sobrescritos.", () -> new Thread(() -> {
            String msg;
            try {
                Backup.importar(this);
                msg = "Backup importado.";
            } catch (Exception e) {
                msg = "Não consegui importar: " + e.getMessage();
            }
            final String m = msg;
            runOnUiThread(() -> Ui.dialogo(this).setTitle("Backup").setMessage(m)
                    .setPositiveButton("OK", (d, w) -> montar()).show());
        }).start());
    }

    private String versao() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return "Versão " + pi.versionName + " (build " + pi.versionCode + ")";
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------------------------------------------------------- ações

    private void confirmar(String tit, String msg, Runnable sim) {
        Ui.dialogo(this).setTitle(tit).setMessage(msg).setPositiveButton("Sim", (d, w) -> sim.run())
                .setNegativeButton("Cancelar", null).show();
    }

    private void escolherDados() {
        String[] op = {"Padrão (Android/data)", "Personalizada…"};
        Ui.dialogo(this).setTitle("Pasta de dados").setItems(op, (d, w) -> {
            if (w == 0) { Prefs.setPastaDados(this, ""); montar(); }
            else escolherPasta(c -> { Prefs.setPastaDados(this, c); montar(); });
        }).setMessage(null).show();
    }

    private void escolherSaves() {
        String[] op = {"Na pasta de dados (saves/)", "Ao lado do jogo", "Pasta personalizada…"};
        Ui.dialogo(this).setTitle("Onde guardar os saves").setItems(op, (d, w) -> {
            if (w == 0) { Prefs.setModoSave(this, Prefs.SAVE_DADOS); montar(); }
            else if (w == 1) { Prefs.setModoSave(this, Prefs.SAVE_AO_LADO); montar(); }
            else escolherPasta(c -> {
                Prefs.setPastaSavePersonalizada(this, c);
                Prefs.setModoSave(this, Prefs.SAVE_PERSONALIZADA);
                montar();
            });
        }).show();
    }

    private void escolherPerfilPadrao() {
        final List<String> nomes = new ArrayList<>();
        nomes.add("Nenhum (só o do jogo)");
        nomes.addAll(Controles.perfis(this));
        Ui.dialogo(this).setTitle("Perfil padrão").setItems(nomes.toArray(new String[0]), (d, w) -> {
            Controles.setPerfilPadrao(this, w == 0 ? "" : nomes.get(w));
            montar();
        }).show();
    }

    private void editarPerfil(String nome) {
        Intent i = new Intent(this, PerfilActivity.class);
        if (nome != null) i.putExtra("nome", nome);
        startActivity(i);
    }
}

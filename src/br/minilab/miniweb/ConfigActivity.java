package br.minilab.miniweb;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Configurações: Pastas, Saves, Controles, Geral e Sobre. */
public class ConfigActivity extends Base {
    private LinearLayout lista;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.FUNDO);
        lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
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

    private void montar() {
        lista.removeAllViews();
        add(Ui.titulo(this, "Configurações"));

        // ---------------------------------------------------------------- Pastas
        add(Ui.secao(this, "Pastas"));
        if (!Prefs.podeLerArquivos()) {
            add(Ui.linha(this, "Acesso aos arquivos: não permitido", "Toque para permitir", null, v -> pedirAcessoArquivos()));
        }
        String dados = Prefs.pastaDadosEscolhida(this);
        add(Ui.linha(this, "Pasta de dados", (dados.isEmpty() ? "Padrão: " : "Personalizada: ") + Prefs.pastaDados(this).getPath(),
                null, v -> escolherDados()));

        add(Ui.texto(this, "  Pastas de jogos", 14, Ui.TEXTO2));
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

        add(Ui.texto(this, "  Jogos avulsos", 14, Ui.TEXTO2));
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

        // ---------------------------------------------------------------- Saves
        add(Ui.secao(this, "Saves"));
        add(Ui.linha(this, "Onde guardar os saves", Prefs.descricaoSave(this), null, v -> escolherSaves()));
        add(Ui.texto(this, "  O save do jogo é copiado para <nome>.sav.json ao sair (e a cada minuto) e restaurado ao abrir. Savestate não existe em jogo web.", 13, Ui.TEXTO2));

        // ---------------------------------------------------------------- Controles
        add(Ui.secao(this, "Controles"));
        add(Ui.texto(this, "  Os botões sempre funcionam como um controle (API Gamepad). Um perfil faz os botões também apertarem teclas, para jogos só de teclado.", 13, Ui.TEXTO2));
        String pp = Controles.perfilPadrao(this);
        add(Ui.linha(this, "Perfil padrão", pp.isEmpty() ? "Nenhum (só o do jogo)" : pp, null, v -> escolherPerfilPadrao()));
        for (final String n : Controles.perfis(this)) {
            add(Ui.linha(this, n, "Perfil de controle (toque para editar)", lixeira(v -> confirmar("Apagar o perfil?", n, () -> {
                Controles.apagarPerfil(this, n);
                if (n.equals(Controles.perfilPadrao(this))) Controles.setPerfilPadrao(this, "");
                montar();
            })), v -> editarPerfil(n)));
        }
        add(Ui.linha(this, "+ Novo perfil de controle", null, null, v -> editarPerfil(null)));

        // ---------------------------------------------------------------- Geral
        add(Ui.secao(this, "Geral"));
        add(Ui.linha(this, "Refazer o assistente", "Configuração inicial passo a passo", null, v -> {
            startActivity(new Intent(this, AssistenteActivity.class));
            finish();
        }));
        add(Ui.linha(this, "Limpar cache de capas", null, null, v -> {
            java.io.File[] fs = Prefs.pastaCapas(this).listFiles();
            if (fs != null) for (java.io.File f : fs) f.delete();
            android.widget.Toast.makeText(this, "Cache limpo.", android.widget.Toast.LENGTH_SHORT).show();
        }));

        // ---------------------------------------------------------------- Sobre
        add(Ui.secao(this, "Sobre"));
        add(Ui.linha(this, "Sobre o miniWEB", versao(), null, v -> sobre()));
    }

    private String versao() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return "Versão " + pi.versionName + " (build " + pi.versionCode + ")";
        } catch (Exception e) {
            return "";
        }
    }

    private void sobre() {
        String data = "";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            data = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT).format(new Date(pi.lastUpdateTime));
        } catch (Exception ignorado) { }
        TextView t = Ui.texto(this, "miniWEB — player de jogos web offline\n" + versao() + "\nInstalado em " + data
                + "\n\nUm projeto miniLAB, de Victor Iemini, feito com Claude Code."
                + "\n\nCada jogo é um arquivo .web (um .zip com o index.html). O jogo roda na WebView do Android, sem internet e sem acesso aos seus arquivos."
                + "\n\nCréditos e licenças\n• Decodificador Brotli — © Brotli Authors, licença MIT (github.com/google/brotli)."
                + "\n• Os jogos pertencem aos seus autores.", 15, Ui.TEXTO);
        int p = Ui.dp(this, 20);
        t.setPadding(p, p, p, p);
        ScrollView s = new ScrollView(this);
        s.addView(t);
        Ui.dialogo(this).setTitle("Sobre").setView(s).setPositiveButton("OK", null).show();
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

package br.minilab.miniweb;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Configurações de um jogo: perfil de controle, controle virtual e orientação. */
public class JogoConfigActivity extends Base {
    private String nomeJogo, caminho, chave;
    private Controles.ConfigJogo cfg;
    private LinearLayout col;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        nomeJogo = getIntent().getStringExtra("nome");
        caminho = getIntent().getStringExtra("path");
        chave = getIntent().getStringExtra("chave");
        cfg = Controles.lerConfig(this, chave);
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.FUNDO);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        col.setPadding(p, p, p, p * 2);
        s.addView(col);
        setContentView(s);
        montar();
    }

    private void montar() {
        col.removeAllViews();
        col.addView(Ui.titulo(this, "Configurações do jogo"));
        col.addView(Ui.texto(this, nomeJogo, 14, Ui.TEXTO2));
        col.addView(Ui.secao(this, "Controles"));
        String perfil = cfg.perfil == null ? "Padrão do app" + (Controles.perfilPadrao(this).isEmpty() ? "" : " (" + Controles.perfilPadrao(this) + ")")
                : cfg.perfil.isEmpty() ? "Nenhum (só o do jogo)" : cfg.perfil;
        col.addView(Ui.linha(this, "Perfil de controle", perfil, null, v -> escolherPerfil()));
        String gp = cfg.gamepad == null ? "Do jogo (padrão: ligado)" : cfg.gamepad ? "Ligado" : "Desligado";
        col.addView(Ui.linha(this, "Controle virtual (API Gamepad)", gp, null, v -> escolherGamepad()));
        String cur = cfg.cursor == null ? "Automático (ligado em jogos Flash)" : cfg.cursor ? "Ligado" : "Desligado";
        col.addView(Ui.linha(this, "Cursor no analógico", cur + "\nAnalógico move o cursor; A ou R2 clica", null, v -> escolherCursor()));
        col.addView(Ui.secao(this, "Tela"));
        String or = cfg.orientacao == null ? "Do jogo" : cfg.orientacao.equals("paisagem") ? "Paisagem"
                : cfg.orientacao.equals("retrato") ? "Retrato" : "Livre";
        col.addView(Ui.linha(this, "Orientação", or, null, v -> escolherOrientacao()));
        col.addView(Ui.secao(this, "Save"));
        File sv = Prefs.arquivoSave(this, caminho, nomeJogo, chave);
        col.addView(Ui.linha(this, "Arquivo de save", sv.getPath() + (sv.exists() ? "" : "\n(ainda não existe)"), null, null));
        col.addView(Ui.linha(this, "Voltar ao padrão", "Apaga as configurações deste jogo", null, v -> {
            cfg = new Controles.ConfigJogo();
            salvar();
        }));
    }

    private void salvar() {
        try {
            Controles.gravarConfig(this, chave, cfg);
        } catch (Exception e) {
            Toast.makeText(this, "Erro ao salvar: " + e, Toast.LENGTH_LONG).show();
        }
        montar();
    }

    private void escolherPerfil() {
        final List<String> nomes = new ArrayList<>();
        nomes.add("Padrão do app");
        nomes.add("Nenhum (só o do jogo)");
        List<String> ps = Controles.perfis(this);
        nomes.addAll(ps);
        Ui.dialogo(this).setTitle("Perfil de controle").setItems(nomes.toArray(new String[0]), (d, w) -> {
            cfg.perfil = w == 0 ? null : w == 1 ? "" : nomes.get(w);
            salvar();
        }).show();
    }

    private void escolherGamepad() {
        String[] op = {"Do jogo (padrão: ligado)", "Ligado", "Desligado"};
        Ui.dialogo(this).setTitle("Controle virtual").setItems(op, (d, w) -> {
            cfg.gamepad = w == 0 ? null : w == 1;
            salvar();
        }).show();
    }

    private void escolherCursor() {
        String[] op = {"Automático (ligado em jogos Flash)", "Ligado", "Desligado"};
        Ui.dialogo(this).setTitle("Cursor no analógico").setItems(op, (d, w) -> {
            cfg.cursor = w == 0 ? null : w == 1;
            salvar();
        }).show();
    }

    private void escolherOrientacao() {
        String[] op = {"Do jogo", "Livre", "Paisagem", "Retrato"};
        final String[] val = {null, "livre", "paisagem", "retrato"};
        Ui.dialogo(this).setTitle("Orientação").setItems(op, (d, w) -> {
            cfg.orientacao = val[w];
            salvar();
        }).show();
    }
}

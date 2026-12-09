package br.minilab.miniweb;

import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import org.json.JSONObject;

/** Editor de um perfil de controle: para cada botão, a tecla que ele aperta no jogo. */
public class PerfilActivity extends Base {
    private String original;
    private EditText nome;
    private JSONObject teclado;
    private LinearLayout linhas;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        original = getIntent().getStringExtra("nome");
        teclado = original != null ? Controles.lerPerfil(this, original) : new JSONObject();

        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.FUNDO);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        col.setPadding(p, p, p, p * 2);
        s.addView(col);

        col.addView(Ui.titulo(this, original == null ? "Novo perfil" : "Editar perfil"));
        col.addView(Ui.texto(this, "Nome do perfil", 14, Ui.TEXTO2));
        nome = new EditText(this);
        nome.setSingleLine(true);
        nome.setInputType(InputType.TYPE_CLASS_TEXT);
        nome.setTextColor(Ui.TEXTO);
        nome.setText(original != null ? original : "Teclado");
        nome.setBackground(Ui.fundoFocavel(this, Ui.SUPERFICIE, 12));
        nome.setPadding(p, p / 2, p, p / 2);
        col.addView(nome);
        LinearLayout barra = new LinearLayout(this);
        barra.setPadding(0, p, 0, 0);
        Button sugerir = Ui.botao(this, "Sugestão: setas + Z/X", false);
        Button salvar = Ui.botao(this, "Salvar", true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = p;
        barra.addView(sugerir);
        barra.addView(salvar, lp);
        col.addView(barra);
        col.addView(Ui.secao(this, "Botão → tecla"));
        linhas = new LinearLayout(this);
        linhas.setOrientation(LinearLayout.VERTICAL);
        col.addView(linhas);

        setContentView(s);

        sugerir.setOnClickListener(v -> {
            try {
                teclado = new JSONObject().put("DPAD_UP", "ArrowUp").put("DPAD_DOWN", "ArrowDown")
                        .put("DPAD_LEFT", "ArrowLeft").put("DPAD_RIGHT", "ArrowRight").put("A", "Z")
                        .put("B", "X").put("X", "C").put("Y", "V").put("START", "Enter").put("SELECT", "Escape");
            } catch (Exception ignorado) { }
            montar();
        });
        salvar.setOnClickListener(v -> salvar());
        montar();
    }

    private void montar() {
        linhas.removeAllViews();
        for (final String bt : Controles.BOTOES) {
            String t = teclado.optString(bt, "");
            linhas.addView(Ui.linha(this, Controles.nomeBotao(bt), Controles.nomeTecla(t), null, v -> escolherTecla(bt)));
        }
    }

    private void escolherTecla(final String bt) {
        String[] nomes = new String[Controles.TECLAS.length];
        for (int i = 0; i < nomes.length; i++) nomes[i] = Controles.nomeTecla(Controles.TECLAS[i]);
        int atual = java.util.Arrays.asList(Controles.TECLAS).indexOf(teclado.optString(bt, ""));
        Ui.dialogo(this).setTitle(Controles.nomeBotao(bt)).setSingleChoiceItems(nomes, atual, (d, w) -> {
            try {
                if (Controles.TECLAS[w].isEmpty()) teclado.remove(bt);
                else teclado.put(bt, Controles.TECLAS[w]);
            } catch (Exception ignorado) { }
            d.dismiss();
            montar();
        }).show();
    }

    private void salvar() {
        String n = Controles.arquivoSeguro(nome.getText().toString());
        if (n.isEmpty()) {
            Toast.makeText(this, "Dê um nome ao perfil.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (original != null && !original.equals(n)) {
                Controles.apagarPerfil(this, original);
                if (original.equals(Controles.perfilPadrao(this))) Controles.setPerfilPadrao(this, n);
            }
            Controles.gravarPerfil(this, n, teclado);
            Toast.makeText(this, "Perfil salvo.", Toast.LENGTH_SHORT).show();
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "Erro ao salvar: " + e, Toast.LENGTH_LONG).show();
        }
    }
}

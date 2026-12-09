package br.minilab.miniweb;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

/** Base das telas do app: tema escuro, seletor de pasta/arquivo e pedido de acesso aos arquivos. */
abstract class Base extends Activity {
    interface ComCaminho { void receber(String caminho); }

    private static final int REQ_PASTA = 101, REQ_ARQUIVO = 102;
    private ComCaminho retorno;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.FUNDO);
        getWindow().setNavigationBarColor(Ui.FUNDO);
    }

    void escolherPasta(ComCaminho r) {
        retorno = r;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_PASTA);
        } catch (Exception e) {
            Toast.makeText(this, "Este aparelho não tem seletor de pastas.", Toast.LENGTH_LONG).show();
        }
    }

    void escolherJogo(ComCaminho r) {
        retorno = r;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_ARQUIVO);
        } catch (Exception e) {
            Toast.makeText(this, "Este aparelho não tem seletor de arquivos.", Toast.LENGTH_LONG).show();
        }
    }

    void pedirAcessoArquivos() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception ignorado) { }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null || retorno == null) return;
        String caminho = req == REQ_PASTA ? Prefs.caminhoDaArvore(data.getData())
                : Prefs.caminhoDoDocumento(data.getData());
        if (caminho == null) {
            Toast.makeText(this, "Escolha pelo armazenamento interno ou cartão SD (não por Downloads/Recentes).",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (req == REQ_ARQUIVO && !caminho.toLowerCase().endsWith(".web")) {
            Toast.makeText(this, "Escolha um arquivo .web", Toast.LENGTH_LONG).show();
            return;
        }
        ComCaminho r = retorno;
        retorno = null;
        r.receber(caminho);
    }
}

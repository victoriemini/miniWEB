package br.minilab.miniweb;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Perfis de controle (botão do portátil → tecla do jogo) e configurações por jogo.
 * Ficam na pasta de dados: perfis/<nome>.json e jogos/<chave do jogo>.json (ver Ident).
 */
final class Controles {
    private Controles() { }

    /** Botões do portátil, na ordem do mapeamento "standard" da API Gamepad. */
    static final String[] BOTOES = {"A", "B", "X", "Y", "L1", "R1", "L2", "R2", "SELECT", "START",
            "THUMBL", "THUMBR", "DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT", "MODE"};
    static final String[] NOMES_BOTOES = {"A", "B", "X", "Y", "L1", "R1", "L2", "R2", "Select", "Start",
            "L3 (analógico esq.)", "R3 (analógico dir.)", "Direcional ↑", "Direcional ↓", "Direcional ←",
            "Direcional →", "Home/Guia"};
    /** Teclas oferecidas no editor (nomes do JavaScript). */
    static final String[] TECLAS = {"", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight", "Space", "Enter",
            "Escape", "Shift", "Control", "Alt", "Tab", "Backspace", "Z", "X", "C", "V", "A", "S", "D", "W",
            "Q", "E", "R", "F", "P", "M", "I", "J", "K", "L", "1", "2", "3", "4", "5"};

    static final String PERFIL_DO_JOGO = "";          // usa só o miniweb.json do jogo
    static final String ORIENT_LIVRE = "livre";

    // ---------------------------------------------------------------- perfis

    static File pastaPerfis(Context c) { return Prefs.sub(c, "perfis"); }

    static List<String> perfis(Context c) {
        List<String> r = new ArrayList<>();
        File[] fs = pastaPerfis(c).listFiles();
        if (fs != null) for (File f : fs) {
            String n = f.getName();
            if (n.endsWith(".json")) r.add(n.substring(0, n.length() - 5));
        }
        Collections.sort(r, String.CASE_INSENSITIVE_ORDER);
        return r;
    }

    /** Mapa botão → tecla do perfil (chaves de BOTOES). */
    static JSONObject lerPerfil(Context c, String nome) {
        if (nome == null || nome.isEmpty()) return new JSONObject();
        try {
            JSONObject o = new JSONObject(ler(new File(pastaPerfis(c), arquivoSeguro(nome) + ".json")));
            JSONObject t = o.optJSONObject("teclado");
            return t != null ? t : new JSONObject();
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static void gravarPerfil(Context c, String nome, JSONObject teclado) throws Exception {
        JSONObject o = new JSONObject().put("nome", nome).put("teclado", teclado);
        Prefs.gravarAtomico(new File(pastaPerfis(c), arquivoSeguro(nome) + ".json"), o.toString(2));
    }

    static void apagarPerfil(Context c, String nome) {
        new File(pastaPerfis(c), arquivoSeguro(nome) + ".json").delete();
    }

    static String perfilPadrao(Context c) { return Prefs.sp(c).getString("perfilPadrao", PERFIL_DO_JOGO); }
    static void setPerfilPadrao(Context c, String n) { Prefs.sp(c).edit().putString("perfilPadrao", n).apply(); }

    // ---------------------------------------------------------------- por jogo

    static final class ConfigJogo {
        String perfil = null;          // null = segue o padrão do app; "" = só o do jogo; nome = perfil
        String orientacao = null;      // null = do jogo; livre | paisagem | retrato
        Boolean gamepad = null;        // null = do jogo
        Boolean cursor = null;         // cursor no analógico; null = automático (ligado em jogos Flash)
    }

    static File arquivoConfig(Context c, String chave) {
        return new File(Prefs.sub(c, "jogos"), Ident.arquivo(chave) + ".json");
    }

    static ConfigJogo lerConfig(Context c, String chave) {
        ConfigJogo cj = new ConfigJogo();
        try {
            JSONObject o = new JSONObject(ler(arquivoConfig(c, chave)));
            if (o.has("perfil")) cj.perfil = o.getString("perfil");
            if (o.has("orientacao")) cj.orientacao = o.getString("orientacao");
            if (o.has("gamepad")) cj.gamepad = o.getBoolean("gamepad");
            if (o.has("cursor")) cj.cursor = o.getBoolean("cursor");
        } catch (Exception ignorado) { }
        return cj;
    }

    static void gravarConfig(Context c, String chave, ConfigJogo cj) throws Exception {
        JSONObject o = new JSONObject();
        if (cj.perfil != null) o.put("perfil", cj.perfil);
        if (cj.orientacao != null) o.put("orientacao", cj.orientacao);
        if (cj.gamepad != null) o.put("gamepad", cj.gamepad);
        if (cj.cursor != null) o.put("cursor", cj.cursor);
        File f = arquivoConfig(c, chave);
        if (o.length() == 0) f.delete();
        else Prefs.gravarAtomico(f, o.toString(2));
    }

    // ---------------------------------------------------------------- utilidades

    static String nomeBotao(String chave) {
        int i = Arrays.asList(BOTOES).indexOf(chave);
        return i >= 0 ? NOMES_BOTOES[i] : chave;
    }

    static String nomeTecla(String t) {
        return t == null || t.isEmpty() ? "Nenhuma" : t;
    }

    static String arquivoSeguro(String s) {
        return s.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
    }

    static String ler(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) != -1) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

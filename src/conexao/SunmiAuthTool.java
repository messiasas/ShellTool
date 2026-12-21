package conexao;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/* Conversa com o SunmiAuthTool (programa Windows) por UI Automation, através do script
recursos/prepare_terminals/sunmi_auth.ps1, que é extraído para uma pasta temporária e rodado no PowerShell.
O operador abre a ferramenta e faz o login; aqui só se confere se ela está aberta e logada. */
public class SunmiAuthTool {

    private static final String RECURSO_SCRIPT = "/recursos/prepare_terminals/sunmi_auth.ps1";

    // Resposta do script: os pares CHAVE=valor e, se houve falha, a mensagem de ERRO
    public static class Resposta {
        public final Map<String, String> valores = new LinkedHashMap<>();
        public final List<String> linhas = new ArrayList<>();
        public String erro;

        public boolean ok() {
            return erro == null;
        }

        public boolean sim(String chave) {
            return "1".equals(valores.get(chave));
        }

        public String valor(String chave) {
            String v = valores.get(chave);
            return v == null ? "" : v;
        }
    }

    private Path script;

    // Os únicos tipos que o ShellTool dispara (o script recusa qualquer outro)
    public enum Tipo {
        // Libera a gravação da ROM (modo sunmiboot); não reinicia o terminal
        EN_ROM_DL,
        // Liga o ADB; a ferramenta reinicia o terminal (Sim no diálogo)
        APP_DEBUG
    }

    // Só lê a ferramenta: aberta, logada, SN do terminal e créditos
    public Resposta status() throws IOException {
        return rodar("status", Tipo.APP_DEBUG, 30);
    }

    // Seleciona o tipo, clica em Do Auth e fecha o diálogo de sucesso. Gasta 1 crédito do tipo.
    public Resposta autorizar(Tipo tipo) throws IOException {
        return rodar("auth", tipo, 180);
    }

    private Resposta rodar(String modo, Tipo tipo, int timeoutSeg) throws IOException {
        ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", extrairScript().toString(), "-Modo", modo, "-Tipo", tipo.name());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        p.getOutputStream().close();

        byte[][] saida = new byte[1][];
        Thread leitor = new Thread(() -> {
            try {
                saida[0] = p.getInputStream().readAllBytes();
            } catch (IOException e) {
                saida[0] = new byte[0];
            }
        });
        leitor.setDaemon(true);
        leitor.start();

        Resposta r = new Resposta();
        try {
            if (!p.waitFor(timeoutSeg, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                r.erro = "SunmiAuthTool script did not finish within " + timeoutSeg + " s.";
                return r;
            }
            leitor.join(2000);
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            r.erro = "Interrupted.";
            return r;
        }

        String texto = saida[0] == null ? "" : new String(saida[0], StandardCharsets.UTF_8);
        if (texto.startsWith("﻿")) {
            texto = texto.substring(1);
        }
        for (String linha : texto.replace("\r", "").split("\n")) {
            if (linha.isBlank()) {
                continue;
            }
            r.linhas.add(linha);
            int igual = linha.indexOf('=');
            if (igual > 0 && linha.substring(0, igual).matches("[A-Z_]+")) {
                r.valores.put(linha.substring(0, igual), linha.substring(igual + 1).trim());
            }
        }
        if (r.valores.containsKey("ERRO")) {
            r.erro = r.valores.get("ERRO");
        } else if (p.exitValue() != 0) {
            r.erro = "SunmiAuthTool script failed (exit code " + p.exitValue() + "): "
                    + String.join(" | ", r.linhas);
        }
        return r;
    }

    // Extrai o script uma vez por execução do ShellTool (sempre a versão que veio no programa)
    private synchronized Path extrairScript() throws IOException {
        if (script != null && Files.isRegularFile(script)) {
            return script;
        }
        try (InputStream in = SunmiAuthTool.class.getResourceAsStream(RECURSO_SCRIPT)) {
            if (in == null) {
                throw new IOException("Resource not found: " + RECURSO_SCRIPT);
            }
            Path pasta = Files.createTempDirectory("shelltool-sunmi");
            Path destino = pasta.resolve("sunmi_auth.ps1");
            // Com BOM, para o Windows PowerShell 5.1 ler os acentos do script como UTF-8
            byte[] conteudo = in.readAllBytes();
            byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
            boolean temBom = conteudo.length >= 3 && conteudo[0] == bom[0] && conteudo[1] == bom[1] && conteudo[2] == bom[2];
            try (var out = Files.newOutputStream(destino)) {
                if (!temBom) {
                    out.write(bom);
                }
                out.write(conteudo);
            }
            destino.toFile().deleteOnExit();
            pasta.toFile().deleteOnExit();
            script = destino;
            return script;
        }
    }
}

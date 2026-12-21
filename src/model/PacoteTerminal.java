package model;

import java.nio.file.Path;
import java.nio.file.Paths;

/* Um pacote da aba Prepare Terminals: o modo final do terminal, o OS (.zip) a gravar e,
opcionalmente, a aplicação (.apk) instalada no fim. O factory reset é sempre feito. */
public class PacoteTerminal {

    private String nome;
    private boolean debug;
    private String arquivoOs;
    private String arquivoApp;

    public PacoteTerminal(String nome, boolean debug, String arquivoOs, String arquivoApp) {
        this.nome = nome;
        this.debug = debug;
        this.arquivoOs = arquivoOs;
        this.arquivoApp = arquivoApp == null ? "" : arquivoApp;
    }

    public String getNome() {
        return nome;
    }

    public boolean isDebug() {
        return debug;
    }

    public String getArquivoOs() {
        return arquivoOs;
    }

    public String getArquivoApp() {
        return arquivoApp == null ? "" : arquivoApp;
    }

    public String getModo() {
        return debug ? "Debug" : "Release";
    }

    // Texto mostrado na lista de pacotes do lado esquerdo
    @Override
    public String toString() {
        return nome;
    }

    /* Nome do SO para o bloquinho: a pasta do sunmiboot_scatter.txt (ex.: P2-A11_user_4.0.79_290_20260724).
    Pacotes antigos, criados com o .zip, mostram o nome do arquivo. */
    public static String nomeDoSo(String caminho) {
        String arquivo = nomeDoArquivo(caminho);
        if (!arquivo.equalsIgnoreCase("sunmiboot_scatter.txt")) {
            return arquivo;
        }
        try {
            Path pasta = Paths.get(caminho).getParent();
            return pasta == null || pasta.getFileName() == null ? arquivo : pasta.getFileName().toString();
        } catch (RuntimeException e) {
            return arquivo;
        }
    }

    // Só o nome do arquivo, para mostrar no bloquinho
    public static String nomeDoArquivo(String caminho) {
        if (caminho == null || caminho.isBlank()) {
            return "";
        }
        try {
            return Paths.get(caminho).getFileName().toString();
        } catch (RuntimeException e) {
            return caminho;
        }
    }
}

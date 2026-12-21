package conexao;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/* Lê o sunmiboot_scatter.txt do SO (P2-A11): uma linha por comando do sunmiboot, ex.:
       sunmiboot flash recovery recovery.img
       sunmiboot reboot
   Os arquivos ficam na mesma pasta do scatter. Só "flash <partição> <arquivo>" e "reboot" são aceitos:
   qualquer outro comando faz o arquivo ser recusado, para nada inesperado ser mandado ao terminal. */
public class ScatterSunmiboot {

    public static final String NOME_ARQUIVO = "sunmiboot_scatter.txt";

    // Um comando: os argumentos depois de "sunmiboot" (ex.: [flash, recovery, C:\...\recovery.img])
    public static class Comando {
        public final List<String> args;

        Comando(List<String> args) {
            this.args = args;
        }

        public boolean ehFlash() {
            return args.get(0).equals("flash");
        }

        public String particao() {
            return ehFlash() ? args.get(1) : "";
        }

        @Override
        public String toString() {
            return "sunmiboot " + String.join(" ", args);
        }
    }

    private final Path arquivo;
    private final List<Comando> comandos;

    private ScatterSunmiboot(Path arquivo, List<Comando> comandos) {
        this.arquivo = arquivo;
        this.comandos = comandos;
    }

    public Path getArquivo() {
        return arquivo;
    }

    public List<Comando> getComandos() {
        return comandos;
    }

    public List<Comando> getFlashes() {
        List<Comando> lista = new ArrayList<>();
        for (Comando c : comandos) {
            if (c.ehFlash()) {
                lista.add(c);
            }
        }
        return lista;
    }

    // Nome da pasta do SO (ex.: P2-A11_user_4.0.79_290_20260724), para mostrar ao usuário
    public String getNomeSo() {
        Path pasta = arquivo.getParent();
        return pasta == null || pasta.getFileName() == null ? arquivo.toString() : pasta.getFileName().toString();
    }

    /* Lê e confere o scatter: comandos conhecidos e todos os arquivos presentes na pasta.
    Lança IOException com a explicação se algo estiver errado. */
    public static ScatterSunmiboot ler(Path arquivo) throws IOException {
        if (!Files.isRegularFile(arquivo)) {
            throw new IOException("File not found: " + arquivo);
        }
        Path pasta = arquivo.toAbsolutePath().getParent();
        List<Comando> comandos = new ArrayList<>();
        int numero = 0;
        for (String linha : Files.readAllLines(arquivo, StandardCharsets.UTF_8)) {
            numero++;
            String limpa = linha.replace("\uFEFF", "").trim();
            if (limpa.isEmpty() || limpa.startsWith("#")) {
                continue;
            }
            List<String> partes = new ArrayList<>(Arrays.asList(limpa.split("\\s+")));
            if (!partes.get(0).equalsIgnoreCase("sunmiboot")) {
                throw new IOException("Line " + numero + " is not a sunmiboot command: " + limpa);
            }
            partes.remove(0);
            if (partes.size() == 3 && partes.get(0).equals("flash")) {
                Path imagem = pasta.resolve(partes.get(2));
                if (!Files.isRegularFile(imagem)) {
                    throw new IOException("Line " + numero + ": file not found in the OS folder: " + partes.get(2));
                }
                partes.set(2, imagem.toString());
            } else if (!(partes.size() == 1 && partes.get(0).equals("reboot"))) {
                throw new IOException("Line " + numero + ": unsupported command: " + limpa);
            }
            comandos.add(new Comando(partes));
        }
        ScatterSunmiboot scatter = new ScatterSunmiboot(arquivo, comandos);
        if (scatter.getFlashes().isEmpty()) {
            throw new IOException("No \"sunmiboot flash\" command in " + arquivo.getFileName());
        }
        return scatter;
    }
}

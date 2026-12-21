package conexao;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;

/* sunmiboot.exe: o "fastboot" da Sunmi, que grava o SO com o terminal em modo sunmiboot.
Ele vem com as ferramentas da Sunmi (SunmiDownloader, SunmiUpdate...) e não é distribuído com o ShellTool. */
public class Sunmiboot {

    private static final String EXE = "sunmiboot.exe";
    private static final Path PASTA_FERRAMENTAS = Paths.get("C:\\Ferramentas\\Sunmi");

    private final String exe;

    public Sunmiboot(String exe) {
        this.exe = exe;
    }

    public String getExe() {
        return exe;
    }

    /* Onde está o sunmiboot.exe: o caminho do config.txt, senão o mais recente dentro de C:\Ferramentas\Sunmi;
    null se não achar. */
    public static String localizar(String configurado) {
        if (configurado != null && !configurado.isBlank() && new File(configurado).isFile()) {
            return configurado;
        }
        if (!Files.isDirectory(PASTA_FERRAMENTAS)) {
            return null;
        }
        try (Stream<Path> arquivos = Files.find(PASTA_FERRAMENTAS, 4,
                (p, a) -> a.isRegularFile() && p.getFileName().toString().equalsIgnoreCase(EXE))) {
            return arquivos.max(Comparator.comparing(p -> p.toFile().lastModified()))
                    .map(Path::toString).orElse(null);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // SNs dos terminais em modo sunmiboot ("sunmiboot devices": "<SN>\t<modo>" por linha)
    public List<String> dispositivos() throws IOException {
        List<String> sns = new ArrayList<>();
        StringBuilder saida = new StringBuilder();
        rodar(20, saida::append, "devices");
        for (String linha : saida.toString().split("\\r?\\n")) {
            String[] partes = linha.trim().split("\\s+");
            if (partes.length >= 2 && !partes[0].isEmpty() && !partes[0].startsWith("sunmiboot")) {
                sns.add(partes[0].toUpperCase(Locale.ROOT));
            }
        }
        return sns;
    }

    /* Roda "sunmiboot <args>" e repassa cada linha de saída (stdout + stderr) assim que ela chega.
    Devolve o código de saída; -1 se passar do tempo (o processo é encerrado). */
    public int rodar(int timeoutSeg, Consumer<String> aoReceberLinha, String... args) throws IOException {
        List<String> comando = new ArrayList<>();
        comando.add(exe);
        comando.addAll(List.of(args));
        File pastaExe = new File(exe).getAbsoluteFile().getParentFile();
        ProcessBuilder pb = new ProcessBuilder(comando).redirectErrorStream(true);
        // Na pasta do exe, para ele achar as DLLs USB que vêm junto (AdbWinApi.dll)
        if (pastaExe != null && pastaExe.isDirectory()) {
            pb.directory(pastaExe);
        }
        Process p = pb.start();
        p.getOutputStream().close();

        Thread leitor = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String linha;
                while ((linha = r.readLine()) != null) {
                    if (!linha.isBlank()) {
                        aoReceberLinha.accept(linha + "\n");
                    }
                }
            } catch (IOException e) {
                // processo encerrado
            }
        });
        leitor.setDaemon(true);
        leitor.start();
        try {
            if (!p.waitFor(timeoutSeg, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return -1;
            }
            leitor.join(3000);
            return p.exitValue();
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            return -1;
        }
    }
}

package persistencia;

import avaliacao.VereditoFiltroLogs;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.function.Consumer;

/* Log bruto do Filter Logs (o logcat recebido, já mascarado), guardado no PC em ShellTool\filter_logs\.
Durante a captura vai para um arquivo .tmp; ao final, conforme raw_log_keep do config.txt, vira .log ou é apagado.
Nada disso é gravado no terminal. */
public class RepositorioLogsBrutos {

    private static final DateTimeFormatter FORMATO_NOME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final String SUFIXO_TEMPORARIO = ".log.tmp";
    private static final String SUFIXO_LOG = ".log";
    // .tmp que sobrou de uma captura interrompida (programa fechado no meio) é apagado depois de 1 dia
    private static final long HORAS_TEMPORARIO_ABANDONADO = 24;

    private final Path pasta;
    private final Configuracao configuracao;

    public RepositorioLogsBrutos(Configuracao configuracao) {
        this.configuracao = configuracao;
        pasta = PastaDados.obter().resolve("filter_logs");
    }

    public Path getPasta() {
        return pasta;
    }

    // null quando raw_log_keep=never: nem o temporário é criado
    public Gravador iniciar(LocalDateTime inicio) throws IOException {
        if (Configuracao.RAW_LOG_NEVER.equals(configuracao.getRawLogKeep())) {
            return null;
        }
        Files.createDirectories(pasta);
        Path temporario = pasta.resolve("capture_" + inicio.format(FORMATO_NOME) + SUFIXO_TEMPORARIO);
        return new Gravador(temporario);
    }

    /* Fecha o temporário e decide: guarda (renomeia para .log) ou apaga.
    Devolve o caminho final, ou null se o log não foi guardado. */
    public Path concluir(Gravador gravador, VereditoFiltroLogs veredito, String nomeTeste) throws IOException {
        if (gravador == null) {
            return null;
        }
        gravador.fechar();
        if (!deveGuardar(veredito) || gravador.getLinhas() == 0) {
            Files.deleteIfExists(gravador.temporario);
            return null;
        }
        String nome = gravador.temporario.getFileName().toString();
        String base = nome.substring(0, nome.length() - SUFIXO_TEMPORARIO.length())
                + "_" + RepositorioHistorico.limparNome(nomeTeste).replace(' ', '_').replace("&", "and");
        Path destino = pasta.resolve(base + SUFIXO_LOG);
        Files.move(gravador.temporario, destino, StandardCopyOption.REPLACE_EXISTING);
        return destino;
    }

    // Captura que nem começou (erro de conexão): o temporário não interessa
    public void descartar(Gravador gravador) {
        if (gravador == null) {
            return;
        }
        gravador.fechar();
        try {
            Files.deleteIfExists(gravador.temporario);
        } catch (IOException ignorado) {
            // fica para a limpeza de temporários abandonados
        }
    }

    public boolean deveGuardar(VereditoFiltroLogs veredito) {
        switch (configuracao.getRawLogKeep()) {
            case Configuracao.RAW_LOG_ALWAYS:
                return true;
            case Configuracao.RAW_LOG_NEVER:
                return false;
            default:
                return veredito == VereditoFiltroLogs.FAIL || veredito == VereditoFiltroLogs.WARNING;
        }
    }

    // Retenção: apaga .log mais antigos que raw_log_retention_days (0 = nunca) e .tmp abandonados. Devolve quantos apagou
    public int apagarAntigos() {
        if (!Files.isDirectory(pasta)) {
            return 0;
        }
        int dias = configuracao.getRawLogRetentionDays();
        Instant agora = Instant.now();
        int apagados = 0;
        try (DirectoryStream<Path> arquivos = Files.newDirectoryStream(pasta)) {
            for (Path arquivo : arquivos) {
                String nome = arquivo.getFileName().toString();
                try {
                    FileTime modificado = Files.getLastModifiedTime(arquivo);
                    boolean velhoLog = nome.endsWith(SUFIXO_LOG) && dias > 0
                            && modificado.toInstant().isBefore(agora.minus(dias, ChronoUnit.DAYS));
                    boolean tmpAbandonado = nome.endsWith(SUFIXO_TEMPORARIO)
                            && modificado.toInstant().isBefore(agora.minus(HORAS_TEMPORARIO_ABANDONADO, ChronoUnit.HOURS));
                    if ((velhoLog || tmpAbandonado) && Files.deleteIfExists(arquivo)) {
                        apagados++;
                    }
                } catch (IOException ignorado) {
                    // arquivo em uso ou sem permissão: tenta de novo na próxima vez
                }
            }
        } catch (IOException ignorado) {
            // pasta ilegível: nada a limpar
        }
        return apagados;
    }

    /* Recebe as linhas na thread de fundo do monitor. Um erro de escrita não derruba a captura:
    a gravação para e o erro é mostrado no fim. */
    public static class Gravador implements Consumer<String> {
        private final Path temporario;
        private BufferedWriter escritor;
        private long linhas = 0;
        private volatile String erro;

        Gravador(Path temporario) throws IOException {
            this.temporario = temporario;
            escritor = Files.newBufferedWriter(temporario, StandardCharsets.UTF_8);
        }

        @Override
        public synchronized void accept(String linha) {
            if (escritor == null) {
                return;
            }
            try {
                escritor.write(linha);
                escritor.write("\r\n");
                linhas++;
            } catch (IOException ex) {
                erro = ex.getMessage();
                fechar();
            }
        }

        synchronized void fechar() {
            if (escritor == null) {
                return;
            }
            try {
                escritor.close();
            } catch (IOException ex) {
                if (erro == null) {
                    erro = ex.getMessage();
                }
            }
            escritor = null;
        }

        public synchronized long getLinhas() {
            return linhas;
        }

        public String getErro() {
            return erro;
        }

        public Path getTemporario() {
            return temporario;
        }
    }
}

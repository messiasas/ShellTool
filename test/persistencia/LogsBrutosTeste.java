package persistencia;

import avaliacao.MotorFiltroLogs;
import avaliacao.ResumoFiltroLogs;
import avaliacao.TesteFiltroLogs;
import avaliacao.VereditoFiltroLogs;
import model.LogEvent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/* Testes do log bruto (raw_log_keep / raw_log_retention_days) e do registro no histórico.
Roda numa pasta temporária: muda user.home ANTES de qualquer uso de PastaDados. */
public class LogsBrutosTeste {

    private static int passou = 0;
    private static int falhou = 0;

    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory("shelltool-teste");
        System.setProperty("user.home", home.toString());
        Path pastaDados = PastaDados.obter();

        System.out.println("- config defaults");
        Configuracao cfg = configurar(pastaDados, null);
        verificar("default raw_log_keep = on_failure", cfg.getRawLogKeep().equals("on_failure"));
        verificar("default retention = 30", cfg.getRawLogRetentionDays() == 30);
        String gerado = Files.readString(cfg.getArquivo());
        verificar("new config.txt documents both keys",
                gerado.contains("raw_log_keep=on_failure") && gerado.contains("raw_log_retention_days=30"));

        System.out.println("- raw_log_keep=on_failure");
        cfg = configurar(pastaDados, "raw_log_keep=on_failure\nraw_log_retention_days=30\n");
        RepositorioLogsBrutos repo = new RepositorioLogsBrutos(cfg);
        RepositorioLogsBrutos.Gravador g = repo.iniciar(LocalDateTime.of(2026, 11, 30, 10, 0, 0));
        g.accept("11-30 10:00:00.000 I/x(1): line <MASKED>");
        verificar("temporary file exists during capture", Files.exists(g.getTemporario()));
        verificar("PASS -> deleted", repo.concluir(g, VereditoFiltroLogs.PASS, "General Monitoring") == null
                && !Files.exists(g.getTemporario()));
        g = repo.iniciar(LocalDateTime.of(2026, 11, 30, 10, 1, 0));
        g.accept("a");
        g.accept("b");
        Path guardado = repo.concluir(g, VereditoFiltroLogs.FAIL, "Modem & SIM");
        verificar("FAIL -> kept as .log", guardado != null && Files.exists(guardado)
                && guardado.getFileName().toString().equals("capture_2026-11-30_10-01-00_Modem_and_SIM.log"));
        verificar("content with CRLF", Files.readString(guardado).equals("a\r\nb\r\n"));
        g = repo.iniciar(LocalDateTime.of(2026, 11, 30, 10, 2, 0));
        g.accept("x");
        verificar("WARNING -> kept", repo.concluir(g, VereditoFiltroLogs.WARNING, "Data Session") != null);

        System.out.println("- raw_log_keep=always / never / invalid");
        cfg = configurar(pastaDados, "raw_log_keep=always\n");
        repo = new RepositorioLogsBrutos(cfg);
        g = repo.iniciar(LocalDateTime.of(2026, 11, 30, 11, 0, 0));
        g.accept("x");
        verificar("always: PASS kept", repo.concluir(g, VereditoFiltroLogs.PASS, "Auto Recovery") != null);
        cfg = configurar(pastaDados, "raw_log_keep=never\n");
        verificar("never: no temporary file", new RepositorioLogsBrutos(cfg).iniciar(LocalDateTime.now()) == null);
        cfg = configurar(pastaDados, "raw_log_keep=sometimes\nraw_log_retention_days=abc\n");
        verificar("invalid values fall back to defaults",
                cfg.getRawLogKeep().equals("on_failure") && cfg.getRawLogRetentionDays() == 30);

        System.out.println("- retention");
        cfg = configurar(pastaDados, "raw_log_retention_days=30\n");
        repo = new RepositorioLogsBrutos(cfg);
        Path velho = criar(repo.getPasta().resolve("capture_old.log"), 40 * 24);
        Path novo = criar(repo.getPasta().resolve("capture_new.log"), 2 * 24);
        Path tmpVelho = criar(repo.getPasta().resolve("capture_crash.log.tmp"), 30);
        Path tmpNovo = criar(repo.getPasta().resolve("capture_running.log.tmp"), 1);
        Path outro = criar(repo.getPasta().resolve("notes.txt"), 400 * 24);
        int apagados = repo.apagarAntigos();
        verificar("old .log and abandoned .tmp deleted", !Files.exists(velho) && !Files.exists(tmpVelho) && apagados == 2);
        verificar("recent files and other files kept", Files.exists(novo) && Files.exists(tmpNovo) && Files.exists(outro));
        cfg = configurar(pastaDados, "raw_log_retention_days=0\n");
        criar(repo.getPasta().resolve("capture_ancient.log"), 999 * 24);
        verificar("0 = never delete logs", new RepositorioLogsBrutos(cfg).apagarAntigos() == 0);

        System.out.println("- history");
        MotorFiltroLogs motor = new MotorFiltroLogs(LeitorRegrasLog.ler(RegrasFilterLogs.textoPadrao()), false);
        List<LogEvent> ev = new ArrayList<>(motor.processar("11-30 10:00:00.000 E/a(1): SIGSEGV ICCID 89550311000123456789"));
        ResumoFiltroLogs resumo = ResumoFiltroLogs.calcular(TesteFiltroLogs.ESTABILIDADE_SISTEMA, ev, motor);
        Path h = new RepositorioHistorico().salvarFiltroLogs(resumo, LocalDateTime.of(2026, 11, 30, 10, 0, 0),
                LocalDateTime.of(2026, 11, 30, 10, 5, 0), "Prolin | Address: 10.0.0.5:2323", "S920-0AW", "0820123456",
                motor.getRegras().versao, guardado, null);
        String texto = Files.readString(h, StandardCharsets.UTF_8);
        verificar("history file name", h.getFileName().toString().equals("FilterLogs-System_Stability-11-30-26.txt"));
        verificar("history fields", texto.contains("=== Filter Logs: System Stability ===")
                && texto.contains("SN: 0820123456") && texto.contains("PN: S920-0AW")
                && texto.contains("Rules version: 1.0") && texto.contains("Verdict: FAIL")
                && texto.contains("Raw log: " + guardado) && texto.contains("SYS-001 Process crash (signal)"));
        verificar("history masked", texto.contains("<MASKED>") && !texto.contains("89550311000123456789"));
        Path h2 = new RepositorioHistorico().salvarFiltroLogs(resumo, LocalDateTime.of(2026, 11, 30, 10, 0, 0),
                LocalDateTime.of(2026, 11, 30, 10, 5, 0), "File: C:\\x.log", null, null, "1.0", null,
                "not kept (raw_log_keep=on_failure, verdict PASS)");
        verificar("second run gets a numbered name", h2.getFileName().toString().equals("FilterLogs-System_Stability-11-30-26 (2).txt"));
        verificar("missing SN/PN and raw log note", Files.readString(h2).contains("SN: not identified")
                && Files.readString(h2).contains("Raw log: not kept"));

        System.out.println();
        System.out.println(passou + " passed, " + falhou + " failed");
        System.exit(falhou > 0 ? 1 : 0);
    }

    // conteudo == null: apaga o config.txt para o Configuracao criar o padrão
    private static Configuracao configurar(Path pastaDados, String conteudo) throws Exception {
        Files.createDirectories(pastaDados);
        Path arquivo = pastaDados.resolve("config.txt");
        Files.deleteIfExists(arquivo);
        if (conteudo != null) {
            Files.writeString(arquivo, conteudo);
        }
        Configuracao c = new Configuracao();
        c.carregar();
        return c;
    }

    private static Path criar(Path arquivo, long horasAtras) throws Exception {
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, "x");
        Files.setLastModifiedTime(arquivo, FileTime.from(Instant.now().minus(horasAtras, ChronoUnit.HOURS)));
        return arquivo;
    }

    private static void verificar(String descricao, boolean condicao) {
        if (condicao) {
            passou++;
            System.out.println("    ok   " + descricao);
        } else {
            falhou++;
            System.out.println("    FAIL " + descricao);
        }
    }
}

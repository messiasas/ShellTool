package avaliacao;

import model.ConjuntoRegrasLog;
import model.LogEvent;
import model.Severidade;
import persistencia.LeitorRegrasLog;
import persistencia.RegrasFilterLogs;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/* Testes unitários do motor do Filter Logs, com linhas inline (sem arquivos de amostra).
O projeto não usa JUnit: rode a classe (main) e veja "N passed, M failed"; termina com código 1 se algo falhar. */
public class MotorFiltroLogsTeste {

    private static int passou = 0;
    private static int falhou = 0;
    private static ConjuntoRegrasLog padrao;

    public static void main(String[] args) throws Exception {
        padrao = LeitorRegrasLog.ler(RegrasFilterLogs.textoPadrao());
        verificar("default rules load without problems: " + padrao.problemas, padrao.problemas.isEmpty());

        umPadraoPorCategoria();
        severidadePorCodigo();
        csqSoNaMudanca();
        registroSoNaMudanca();
        persistenteViraAlert();
        vozSemDados();
        copsTecnologia();
        sequenciaPorTempo();
        sequenciaPorLinhas();
        ignorar();
        mascara();
        bootZeraEstados();
        linhaComentario();
        linhaSemHorario();
        linhaComCr();
        termReqComTab();
        carenciaIpAposQueda();
        agrupamento();
        contextoAntesDepois();
        placeholdersTabela();
        autoRecuperacao();
        sessaoDadosNaoSubiu();
        causaProvavel();
        sinalNuncaReprova();
        validacaoDoArquivo();
        jsonInvalido();

        System.out.println();
        System.out.println(passou + " passed, " + falhou + " failed");
        if (falhou > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ casos

    private static void umPadraoPorCategoria() {
        caso("one pattern of each category");
        unico("E/app(1): Fatal signal SIGSEGV", "SYS-001", Severidade.ALERT, "system_stability");
        unico("I/wnet(1): +CPIN: NOT INSERTED", "MOD-003", Severidade.ALERT, "modem_sim");
        unico("I/wnet(1): +CREG: 2,1,\"FFFE\",\"0001\"", "REG-001", Severidade.WARNING, "registration");
        unico("I/pppd(1): rcvd LCP Input code=Term Req id=0x2", "DS-001", Severidade.ALERT, "data_session");
        unico("I/app(1): Erro de conexao (1 de 3)", "IP-002", Severidade.WARNING, "ip_connectivity");
        unico("I/app(1): Reiniciando PDP apos erro", "AR-001", Severidade.INFO, "auto_recovery");
        List<LogEvent> sinal = processar(novo(), "I/at(1): +CSQ: 8,99");
        verificar("signal: CSQ 8 -> WARNING Weak signal", sinal.size() == 1
                && sinal.get(0).getSeveridade() == Severidade.WARNING && sinal.get(0).getCategoria().equals("signal"));
    }

    private static void severidadePorCodigo() {
        caso("severity_by_code (+CME ERROR)");
        verificar("CME 3 is IGNORE -> no event", processar(novo(), "+CME ERROR: 3").isEmpty());
        LogEvent e10 = unico("+CME ERROR: 10", "MOD-004", Severidade.ALERT, "modem_sim");
        verificar("CME 10 action uses the table text", e10 != null && e10.getAcao().equals("Code 10: SIM not inserted"));
        LogEvent e999 = unico("+CME ERROR: 999", "MOD-004", Severidade.WARNING, "modem_sim");
        verificar("unknown code uses default", e999 != null && e999.getAcao().equals("Code 999: unmapped code"));
    }

    private static void csqSoNaMudanca() {
        caso("CSQ emits only when the state changes");
        MotorFiltroLogs m = novo();
        verificar("first normal reading: silent", processar(m, "+CSQ: 20,99").isEmpty());
        verificar("same state: silent", processar(m, "+CSQ: 22,99").isEmpty());
        List<LogEvent> fraco = processar(m, "+CSQ: 10,99");
        verificar("weak -> WARNING", fraco.size() == 1 && fraco.get(0).getNomeRegra().equals("Weak signal"));
        verificar("still weak: silent", processar(m, "+CSQ: 9,99").isEmpty());
        List<LogEvent> sem = processar(m, "+CSQ: 99,99");
        verificar("99 -> WARNING No signal", sem.size() == 1 && sem.get(0).getNomeRegra().equals("No signal"));
        List<LogEvent> volta = processar(m, "+CSQ: 25,99");
        verificar("back to normal -> INFO", volta.size() == 1 && volta.get(0).getSeveridade() == Severidade.INFO);
        verificar("min/avg ignore 99", m.getCsqMinimo() == 9 && Math.abs(m.getCsqMedio() - 17.2) < 0.01);
    }

    private static void registroSoNaMudanca() {
        caso("REG emits only when the state changes");
        MotorFiltroLogs m = novo();
        verificar("first registered: silent", processar(m, "+CREG: 0,1").isEmpty());
        verificar("same: silent", processar(m, "+CREG: 0,1").isEmpty());
        List<LogEvent> busca = processar(m, "+CREG: 0,2");
        verificar("searching -> WARNING", busca.size() == 1 && busca.get(0).getSeveridade() == Severidade.WARNING);
        verificar("still searching: silent", processar(m, "+CREG: 2,2,\"00C1\",\"1234\"").isEmpty());
        List<LogEvent> negado = processar(m, "+CREG: 0,3");
        verificar("denied -> immediate ALERT", negado.size() == 1 && negado.get(0).getSeveridade() == Severidade.ALERT);
        List<LogEvent> ok = processar(m, "+CREG: 0,5");
        verificar("roaming after problem -> INFO", ok.size() == 1 && ok.get(0).getSeveridade() == Severidade.INFO);
        List<LogEvent> cg = processar(m, "+CGREG status:2");
        verificar("\"+CGREG status:N\" form is recognized", cg.size() == 1 && cg.get(0).getNomeRegra().startsWith("CGREG"));
    }

    private static void persistenteViraAlert() {
        caso("ALERT_IF_PERSISTENT becomes ALERT after the timeout");
        MotorFiltroLogs m = novo();
        List<LogEvent> entra = processar(m, t("10:00:00") + "+CGREG: 0,2");
        verificar("enters searching -> WARNING", entra.size() == 1 && entra.get(0).getSeveridade() == Severidade.WARNING);
        verificar("30 s later: nothing", processar(m, t("10:00:30") + "I/x(1): something").isEmpty());
        List<LogEvent> alerta = processar(m, t("10:01:01") + "I/x(1): something else");
        verificar("61 s later -> ALERT", alerta.size() == 1 && alerta.get(0).getSeveridade() == Severidade.ALERT
                && alerta.get(0).getIdRegra().equals("VAL-REG"));
        verificar("ALERT only once", processar(m, t("10:05:00") + "I/x(1): more").isEmpty());

        MotorFiltroLogs m2 = novo();
        processar(m2, t("10:00:00") + "+CEREG: 0,4");
        List<LogEvent> m2ev = processar(m2, t("10:02:00") + "+CSQ: 20,99");
        verificar("any later line past the timeout -> ALERT (CEREG unknown)",
                m2ev.size() == 1 && m2ev.get(0).getSeveridade() == Severidade.ALERT);
        MotorFiltroLogs m3 = novo();
        processar(m3, t("10:00:00") + "+CEREG: 0,2");
        processar(m3, t("10:00:20") + "+CEREG: 0,1");
        verificar("recovered before timeout -> no ALERT", processar(m3, t("10:03:00") + "x").isEmpty());
    }

    private static void vozSemDados() {
        caso("CGREG = 0 with CREG = 1 -> Voice only, no data");
        MotorFiltroLogs m = novo();
        processar(m, "+CREG: 0,1");
        List<LogEvent> ev = processar(m, "+CGREG: 0,0");
        verificar("WARNING Voice only, no data", contem(ev, e -> e.getNomeRegra().equals("Voice only, no data")));
        verificar("not repeated", !contem(processar(m, "+CGREG: 0,0"), e -> e.getNomeRegra().startsWith("Voice")));
        MotorFiltroLogs m2 = novo();
        processar(m2, "+CREG: 0,1");
        processar(m2, "+CEREG: 0,1");
        verificar("CEREG registered (LTE) -> data is fine",
                !contem(processar(m2, "+CGREG: 0,0"), e -> e.getNomeRegra().startsWith("Voice")));
    }

    private static void copsTecnologia() {
        caso("COPS technology changes");
        MotorFiltroLogs m = novo();
        verificar("first reading: silent", processar(m, "+COPS: 0,0,\"VIVO\",7").isEmpty());
        List<LogEvent> desce = processar(m, "+COPS: 0,0,\"VIVO\",2");
        verificar("4G -> 3G WARNING", desce.size() == 1 && desce.get(0).getSeveridade() == Severidade.WARNING);
        List<LogEvent> sobe = processar(m, "+COPS: 0,0,\"VIVO\",7");
        verificar("3G -> 4G INFO", sobe.size() == 1 && sobe.get(0).getSeveridade() == Severidade.INFO);
        List<LogEvent> dereg = processar(m, "+COPS: 2");
        verificar("+COPS: 2 -> Deregistered", dereg.size() == 1 && dereg.get(0).getNomeRegra().equals("Deregistered"));
        verificar("technology changes recorded", m.getTrocasTecnologia().size() == 2);
    }

    private static void sequenciaPorTempo() {
        caso("sequence by time window (SEQ-002)");
        MotorFiltroLogs m = novo();
        int emitidos = 0;
        for (int i = 0; i < 7; i++) {
            emitidos += contar(processar(m, t("10:00:0" + i) + "D/pppd(1): LCP Input code=LCP Echo Req"), "SEQ-002");
        }
        verificar("one event per burst", emitidos == 1);
        MotorFiltroLogs m2 = novo();
        int espalhados = 0;
        for (int i = 0; i < 6; i++) {
            espalhados += contar(processar(m2, t("10:0" + i + ":00") + "LCP Input code=LCP Echo Req"), "SEQ-002");
        }
        verificar("spread over minutes -> no event", espalhados == 0);
        MotorFiltroLogs m3 = novo();
        LogEvent ev = null;
        for (int i = 0; i < 5; i++) {
            for (LogEvent e : processar(m3, t("10:00:1" + i) + "LCP Input code=LCP Echo Req")) {
                ev = e;
            }
        }
        verificar("placeholders {n} and {window}", ev != null && ev.getAcao().startsWith("5 Echo Req received in 30 s."));
    }

    private static void sequenciaPorLinhas() {
        caso("sequence by line window (SEQ-001, lines without timestamp)");
        MotorFiltroLogs m = novo();
        int n = 0;
        for (int i = 0; i < 3; i++) {
            n += contar(processar(m, "pppd: Send LCP Echo Req id=" + i), "SEQ-001");
        }
        verificar("3 echo requests -> WARNING", n == 1);
        MotorFiltroLogs m2 = novo();
        processar(m2, "pppd: Send LCP Echo Req");
        processar(m2, "pppd: Send LCP Echo Req");
        processar(m2, "pppd: rcvd LCP Echo Reply");
        verificar("reset clears the count", contar(processar(m2, "pppd: Send LCP Echo Req"), "SEQ-001") == 0);
        MotorFiltroLogs m3 = novo();
        processar(m3, "pppd: Send LCP Echo Req");
        processar(m3, "pppd: Send LCP Echo Req");
        for (int i = 0; i < 100; i++) {
            processar(m3, "filler line " + i);
        }
        verificar("outside window_lines -> no event", contar(processar(m3, "pppd: Send LCP Echo Req"), "SEQ-001") == 0);
    }

    private static void ignorar() {
        caso("ignore");
        verificar("ignored line produces no event (SYS-002 would match)",
                processar(novo(), "E/init(1): service 'prolin.system.virtual' died").isEmpty());
        verificar("other service still matches SYS-002",
                contar(processar(novo(), "E/init(1): service 'wnet' died"), "SYS-002") == 1);
        verificar("CEER without error is ignored", processar(novo(), "+CEER: \"No report available\"").isEmpty());
    }

    private static void mascara() {
        caso("mask");
        MotorFiltroLogs m = novo();
        List<LogEvent> ev = processar(m, "E/app(1): SIGSEGV ICCID 89550311000123456789");
        verificar("event line masked", ev.size() == 1 && ev.get(0).getLinha().contains("<MASKED>")
                && !ev.get(0).getLinha().contains("89550311000123456789"));
        verificar("mascarar() for the raw log", m.mascarar("IMEI 356789012345678 ok").equals("IMEI <MASKED> ok"));
        verificar("short numbers kept", m.mascarar("pid 12345").equals("pid 12345"));
    }

    private static void bootZeraEstados() {
        caso("boot marker resets states");
        MotorFiltroLogs m = novo();
        List<LogEvent> b1 = processar(m, "I/pedd(1): INFO: security_level = 1");
        verificar("boot at start of file -> INFO", b1.size() == 1 && b1.get(0).getSeveridade() == Severidade.INFO);
        processar(m, "+CSQ: 10,99");
        verificar("still weak: silent", processar(m, "+CSQ: 10,99").isEmpty());
        List<LogEvent> b2 = processar(m, "I/pedd(1): INFO: security_level = 1");
        verificar("boot mid-capture -> WARNING", b2.size() == 1 && b2.get(0).getSeveridade() == Severidade.WARNING);
        verificar("after boot, weak again is reported", processar(m, "+CSQ: 10,99").size() == 1);
        MotorFiltroLogs vivo = new MotorFiltroLogs(padrao, true);
        verificar("live capture: any boot is a reboot (WARNING)",
                processar(vivo, "INFO: security_level = 1").get(0).getSeveridade() == Severidade.WARNING);
    }

    private static void linhaComentario() {
        caso("line starting with #");
        MotorFiltroLogs m = novo();
        verificar("comment ignored even with SIGSEGV", processar(m, "# tech note: SIGSEGV seen here").isEmpty());
        verificar("indented comment ignored", processar(m, "   # SIGABRT").isEmpty());
        verificar("comment not counted as a line", m.getLinhasLidas() == 0);
    }

    private static void linhaSemHorario() {
        caso("line without timestamp");
        List<LogEvent> ev = processar(novo(), "E/app( 123): Read-only file system");
        verificar("event without time", ev.size() == 1 && ev.get(0).getHorario().isEmpty()
                && ev.get(0).getInstanteMs() == null);
        List<LogEvent> stack = processar(novo(), "    at frame #3 SIGBUS handler");
        verificar("stack-trace continuation line also goes through the rules", contar(stack, "SYS-001") == 1);
        List<LogEvent> comHora = processar(novo(), t("10:00:00") + "E/app(1): SIGSEGV");
        verificar("timestamp kept in event", comHora.get(0).getHorario().equals("11-30 10:00:00.000"));
    }

    private static void linhaComCr() {
        caso("line with \\r");
        List<LogEvent> ev = processar(novo(), "I/pppd(1): LCP Input code=Term Req\r");
        verificar("event found", contar(ev, "DS-001") == 1);
        verificar("no \\r in event line", !ev.get(0).getLinha().contains("\r"));
        verificar("\\r\\n at the end", contar(processar(novo(), "+CPIN: SIM PIN\r\n"), "MOD-003") == 1);
        LogEvent cpin = processar(novo(), "+CPIN: SIM PIN\r").get(0);
        verificar("group without \\r", cpin.getAcao().equals("SIM state: SIM PIN."));
    }

    private static void termReqComTab() {
        caso("\"Term\" and \"Req\" separated by tab");
        verificar("DS-001 with tab", contar(processar(novo(), "pppd: LCP Input code=Term\tReq id=0x3"), "DS-001") == 1);
        verificar("DS-002 with tab", contar(processar(novo(), "pppd: LCP Term\tReq Send"), "DS-002") == 1);
    }

    private static void carenciaIpAposQueda() {
        caso("IP grace period after a session drop");
        MotorFiltroLogs m = novo();
        List<LogEvent> todos = new ArrayList<>();
        todos.addAll(processar(m, t("10:00:00") + "netif_up ppp0"));
        todos.addAll(processar(m, t("10:00:05") + "pppd: LCP Input code=Term Req"));
        List<LogEvent> dentro = processar(m, t("10:00:20") + "app: resolucao falhou. iRet = [-3]");
        todos.addAll(dentro);
        verificar("IP event inside grace is flagged", dentro.size() == 1 && dentro.get(0).isConsequenciaQueda());
        ResumoFiltroLogs r = ResumoFiltroLogs.calcular(TesteFiltroLogs.CONECTIVIDADE_IP, todos, m);
        verificar("IP test ignores it -> PASS", r.getVeredito() == VereditoFiltroLogs.PASS);
        List<LogEvent> fora = processar(m, t("10:01:00") + "app: resolucao falhou. iRet = [-3]");
        todos.addAll(fora);
        verificar("IP event after grace is not flagged", !fora.get(0).isConsequenciaQueda());
        verificar("IP test counts it -> FAIL",
                ResumoFiltroLogs.calcular(TesteFiltroLogs.CONECTIVIDADE_IP, todos, m).getVeredito() == VereditoFiltroLogs.FAIL);
    }

    private static void agrupamento() {
        caso("group_seconds");
        MotorFiltroLogs m = novo();
        LogEvent primeiro = processar(m, t("10:00:00") + "wnet: _wnet_open_uart failed").get(0);
        List<LogEvent> repetido = processar(m, t("10:00:30") + "wnet: _wnet_open_uart failed");
        verificar("repetition returns the same event", repetido.size() == 1 && repetido.get(0) == primeiro);
        verificar("counter incremented", primeiro.getContador() == 2);
        LogEvent depois = processar(m, t("10:01:30") + "wnet: _wnet_open_uart failed").get(0);
        verificar("outside the window -> new event", depois != primeiro && depois.getContador() == 1);
    }

    private static void contextoAntesDepois() {
        caso("context before/after");
        MotorFiltroLogs m = novo();
        for (int i = 1; i <= 25; i++) {
            processar(m, "line " + i);
        }
        LogEvent e = processar(m, "E/app(1): SIGABRT").get(0);
        for (int i = 1; i <= 10; i++) {
            processar(m, "after " + i);
        }
        List<String> ctx = e.getContexto();
        verificar("SYS-001: 20 before + line + 5 after", ctx.size() == 26 && e.getIndiceLinha() == 20
                && ctx.get(0).equals("line 6") && ctx.get(25).equals("after 5"));
    }

    private static void placeholdersTabela() {
        caso("placeholders {N} and {table:N}");
        LogEvent e = processar(novo(), "+CEER: \"PDP deactivated\",38,\"network failure\"").get(0);
        verificar("DS-004 action", e.getAcao().equals("Cause 38: network failure (PDP deactivated)."));
        LogEvent s = processar(novo(), "WNet State 'WNET_STATE_PPP' to 'WNET_STATE_DOWN'").get(0);
        verificar("DS-003 action", s.getAcao().equals("Transition WNET_STATE_PPP -> DOWN."));
    }

    private static void autoRecuperacao() {
        caso("Auto Recovery verdict");
        MotorFiltroLogs m = novo();
        List<LogEvent> ev = new ArrayList<>(processar(m, t("10:00:00") + "x"));
        verificar("none -> PASS", ResumoFiltroLogs.calcular(TesteFiltroLogs.AUTO_RECUPERACAO, ev, m).getVeredito()
                == VereditoFiltroLogs.PASS);
        ev.addAll(processar(m, t("10:00:00") + "Reiniciando PDP apos erro"));
        ev.addAll(processar(m, t("10:20:00") + "Reinicando dados moveis"));
        verificar("some, spread -> WARNING", ResumoFiltroLogs.calcular(TesteFiltroLogs.AUTO_RECUPERACAO, ev, m)
                .getVeredito() == VereditoFiltroLogs.WARNING);
        ev.addAll(processar(m, t("10:22:00") + "Mudanca de tecnologia solicitada"));
        ev.addAll(processar(m, t("10:25:00") + "Reiniciando PDP apos erro"));
        ResumoFiltroLogs r = ResumoFiltroLogs.calcular(TesteFiltroLogs.AUTO_RECUPERACAO, ev, m);
        verificar("3 within 600 s -> FAIL", r.getVeredito() == VereditoFiltroLogs.FAIL && r.getRecuperacoes() == 4);
    }

    private static void sessaoDadosNaoSubiu() {
        caso("Data Session: no session came up");
        MotorFiltroLogs m = novo();
        List<LogEvent> ev = processar(m, "nothing here");
        ResumoFiltroLogs r = ResumoFiltroLogs.calcular(TesteFiltroLogs.SESSAO_DADOS, ev, m);
        verificar("FAIL with summary ALERT", r.getVeredito() == VereditoFiltroLogs.FAIL && r.getAchados().size() == 1);
        processar(m, "WNet State 'WNET_STATE_DIALING' to 'WNET_STATE_PPP'");
        verificar("session up -> PASS", ResumoFiltroLogs.calcular(TesteFiltroLogs.SESSAO_DADOS, ev, m).getVeredito()
                == VereditoFiltroLogs.PASS);
    }

    private static void causaProvavel() {
        caso("General Monitoring: probable root cause");
        MotorFiltroLogs m = novo();
        List<LogEvent> ev = new ArrayList<>();
        ev.addAll(processar(m, "app: resolucao falhou. iRet = [-3]"));
        ev.addAll(processar(m, "pppd: LCP Input code=Term Req"));
        ev.addAll(processar(m, "+CPIN: NOT READY"));
        ResumoFiltroLogs r = ResumoFiltroLogs.calcular(TesteFiltroLogs.MONITORAMENTO_GERAL, ev, m);
        verificar("modem_sim comes first in the chain", r.getCausaProvavel() != null
                && r.getCausaProvavel().startsWith("Modem & SIM - MOD-003"));
        verificar("General verdict FAIL", r.getVeredito() == VereditoFiltroLogs.FAIL);
        verificar("one session drop", r.getQuedasSessao() == 1);
        verificar("summary text in English", r.texto().contains("Probable root cause: Modem & SIM"));
    }

    private static void sinalNuncaReprova() {
        caso("Signal & Technology never fails");
        MotorFiltroLogs m = novo();
        List<LogEvent> ev = new ArrayList<>(processar(m, "+CSQ: 0,99"));
        ResumoFiltroLogs r = ResumoFiltroLogs.calcular(TesteFiltroLogs.SINAL_TECNOLOGIA, ev, m);
        verificar("WARNING at most", r.getVeredito() == VereditoFiltroLogs.WARNING);
        verificar("CSQ min in summary", r.texto().contains("min 0"));
    }

    private static void validacaoDoArquivo() throws Exception {
        caso("rules file validation");
        String json = "{\n"
                + "# comment line from the technician\n"
                + "\"version\": \"9\",\n"
                + "\"tables\": {\"cme\": {\"3\": {\"text\": \"x\", \"severity\": \"BOGUS\"}}},\n"
                + "\"patterns\": [\n"
                + " {\"id\": \"BAD-REGEX\", \"category\": \"c\", \"name\": \"n\", \"pattern\": \"(abc\", \"severity\": \"ALERT\", \"action\": \"a\"},\n"
                + " {\"id\": \"NO-PATTERN\", \"category\": \"c\", \"name\": \"n\", \"severity\": \"ALERT\", \"action\": \"a\"},\n"
                + " {\"id\": \"BAD-SEV\", \"category\": \"c\", \"name\": \"n\", \"pattern\": \"x\", \"severity\": \"CRITICAL\", \"action\": \"a\"},\n"
                + " {\"id\": \"NO-TABLE\", \"category\": \"c\", \"name\": \"n\", \"pattern\": \"x\", \"severity_by_code\": \"nope\", \"action\": \"a\"},\n"
                + " {\"id\": \"GOOD\", \"category\": \"c\", \"name\": \"n\", \"pattern\": \"hello\", \"severity\": \"INFO\", \"action\": \"ok\"}\n"
                + "],\n"
                + "\"sequences\": [{\"id\": \"SEQ-X\", \"category\": \"c\", \"name\": \"n\", \"start\": \"s\", \"min\": 2, \"severity\": \"WARNING\", \"action\": \"a\"}]\n"
                + "}";
        ConjuntoRegrasLog r = LeitorRegrasLog.ler(json);
        verificar("only the valid rule is kept", r.padroes.size() == 1 && r.padroes.get(0).id.equals("GOOD"));
        verificar("version read", r.versao.equals("9"));
        verificar("message for bad regex", temProblema(r, "Rule BAD-REGEX: invalid regex"));
        verificar("message for missing field", temProblema(r, "Rule NO-PATTERN: missing required field \"pattern\""));
        verificar("message for unknown severity", temProblema(r, "Rule BAD-SEV: unknown severity \"CRITICAL\""));
        verificar("message for missing table", temProblema(r, "Rule NO-TABLE:"));
        verificar("message for sequence without window", temProblema(r, "Rule SEQ-X: missing required field \"window_s\""));
        verificar("message for bad table severity", temProblema(r, "Table \"cme\", code \"3\": unknown severity"));
        verificar("valid rule still works", contar(processar(new MotorFiltroLogs(r, false), "hello"), "GOOD") == 1);
    }

    private static void jsonInvalido() {
        caso("invalid JSON");
        try {
            LeitorRegrasLog.ler("{ \"patterns\": [ }");
            verificar("should have thrown", false);
        } catch (java.io.IOException e) {
            verificar("clear message", e.getMessage().startsWith("The rules file is not valid JSON"));
        }
    }

    // ------------------------------------------------------------------ apoio

    private static MotorFiltroLogs novo() {
        return new MotorFiltroLogs(padrao, false);
    }

    private static List<LogEvent> processar(MotorFiltroLogs m, String linha) {
        return m.processar(linha);
    }

    private static String t(String hora) {
        return "11-30 " + hora + ".000 I/tag(  12): ";
    }

    private static LogEvent unico(String linha, String id, Severidade sev, String categoria) {
        List<LogEvent> ev = processar(novo(), linha);
        boolean ok = ev.size() == 1 && ev.get(0).getIdRegra().equals(id) && ev.get(0).getSeveridade() == sev
                && ev.get(0).getCategoria().equals(categoria);
        verificar(id + " " + sev + " (" + categoria + ")" + (ok ? "" : " got " + ev), ok);
        return ev.isEmpty() ? null : ev.get(0);
    }

    private static int contar(List<LogEvent> ev, String id) {
        int n = 0;
        for (LogEvent e : ev) {
            if (e.getIdRegra().equals(id)) {
                n++;
            }
        }
        return n;
    }

    private static boolean contem(List<LogEvent> ev, Predicate<LogEvent> p) {
        for (LogEvent e : ev) {
            if (p.test(e)) {
                return true;
            }
        }
        return false;
    }

    private static boolean temProblema(ConjuntoRegrasLog r, String inicio) {
        for (String p : r.problemas) {
            if (p.startsWith(inicio)) {
                return true;
            }
        }
        System.out.println("      problems: " + r.problemas);
        return false;
    }

    private static void caso(String nome) {
        System.out.println("- " + nome);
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

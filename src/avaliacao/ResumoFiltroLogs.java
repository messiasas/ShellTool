package avaliacao;

import model.ConjuntoRegrasLog;
import model.LogEvent;
import model.Severidade;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/* Resumo e veredito de um teste do Filter Logs, calculado ao parar a captura (ou ao fim do "Analyze file").
Usa os eventos já emitidos e os números que o motor guardou (CSQ, trocas de tecnologia, sessão de dados). */

public class ResumoFiltroLogs {

    // Cadeia da causa provável no General Monitoring
    private static final String[] CADEIA_CAUSA = {
            ConjuntoRegrasLog.MODEM_SIM, ConjuntoRegrasLog.REGISTRATION,
            ConjuntoRegrasLog.DATA_SESSION, ConjuntoRegrasLog.IP_CONNECTIVITY};

    private final TesteFiltroLogs teste;
    private VereditoFiltroLogs veredito = VereditoFiltroLogs.PASS;
    private final List<LogEvent> considerados = new ArrayList<>();
    // categoria -> {ALERT, WARNING, INFO}
    private final Map<String, int[]> porCategoria = new LinkedHashMap<>();
    // Achados do próprio resumo (ex.: nenhuma sessão subiu), com a severidade que pesou no veredito
    private final List<String> achados = new ArrayList<>();
    private Integer csqMinimo;
    private Double csqMedio;
    private List<String> trocasTecnologia = List.of();
    private int quedasSessao;
    private int recuperacoes;
    private String causaProvavel;
    private int ignoradosAposQueda;
    private long linhasLidas;

    private ResumoFiltroLogs(TesteFiltroLogs teste) {
        this.teste = teste;
    }

    public static ResumoFiltroLogs calcular(TesteFiltroLogs teste, List<LogEvent> eventos, MotorFiltroLogs motor) {
        ResumoFiltroLogs r = new ResumoFiltroLogs(teste);
        ConjuntoRegrasLog regras = motor.getRegras();
        r.linhasLidas = motor.getLinhasLidas();
        r.csqMinimo = motor.getCsqMinimo();
        r.csqMedio = motor.getCsqMedio();
        r.trocasTecnologia = new ArrayList<>(motor.getTrocasTecnologia());

        for (LogEvent e : eventos) {
            if (!teste.inclui(e)) {
                continue;
            }
            // No teste de IP, o que acontece logo após a queda da sessão é consequência dela
            if (teste == TesteFiltroLogs.CONECTIVIDADE_IP && e.isConsequenciaQueda()) {
                r.ignoradosAposQueda++;
                continue;
            }
            r.considerados.add(e);
            int[] c = r.porCategoria.computeIfAbsent(e.getCategoria(), k -> new int[3]);
            c[e.getSeveridade().ordinal()]++;
        }

        r.quedasSessao = contarQuedas(eventos, regras.carenciaIpAposQuedaS);

        if (teste == TesteFiltroLogs.AUTO_RECUPERACAO) {
            r.veredito = vereditoRecuperacao(r, regras);
        } else {
            for (LogEvent e : r.considerados) {
                r.veredito = r.veredito.pior(veredito(e.getSeveridade()));
            }
        }

        if (teste == TesteFiltroLogs.SINAL_TECNOLOGIA && r.veredito == VereditoFiltroLogs.FAIL) {
            // Sinal nunca reprova: só indica degradação
            r.veredito = VereditoFiltroLogs.WARNING;
        }

        if (teste == TesteFiltroLogs.SESSAO_DADOS && !motor.isSessaoSubiu()) {
            r.achados.add("ALERT: no data session came up during the capture"
                    + " (no \"netif_up ppp\" / \"WNET_STATE_PPP\" in the log).");
            r.veredito = VereditoFiltroLogs.FAIL;
        }

        if (teste == TesteFiltroLogs.MONITORAMENTO_GERAL) {
            r.causaProvavel = causaProvavel(r.considerados);
        }
        return r;
    }

    private static VereditoFiltroLogs veredito(Severidade s) {
        switch (s) {
            case ALERT:
                return VereditoFiltroLogs.FAIL;
            case WARNING:
                return VereditoFiltroLogs.WARNING;
            default:
                return VereditoFiltroLogs.PASS;
        }
    }

    // Nenhuma recuperação = PASS; algumas = WARNING; recovery_cycles_fail dentro de recovery_window_s = FAIL
    private static VereditoFiltroLogs vereditoRecuperacao(ResumoFiltroLogs r, ConjuntoRegrasLog regras) {
        List<Long> instantes = new ArrayList<>();
        int total = 0;
        for (LogEvent e : r.considerados) {
            total += e.getContador();
            if (e.getInstanteMs() != null) {
                for (int i = 0; i < e.getContador(); i++) {
                    instantes.add(e.getInstanteMs());
                }
            }
        }
        r.recuperacoes = total;
        if (total == 0) {
            return VereditoFiltroLogs.PASS;
        }
        int ciclos = regras.ciclosRecuperacaoFalha;
        long janela = regras.janelaRecuperacaoS * 1000L;
        boolean rajada;
        if (instantes.isEmpty()) {
            // Log sem horário: não dá para medir a janela, então conta o total
            rajada = total >= ciclos;
        } else {
            Collections.sort(instantes);
            rajada = false;
            for (int i = 0, j = 0; j < instantes.size(); j++) {
                while (instantes.get(j) - instantes.get(i) > janela) {
                    i++;
                }
                if (j - i + 1 >= ciclos) {
                    rajada = true;
                    break;
                }
            }
        }
        if (rajada) {
            r.achados.add("ALERT: " + ciclos + " or more recovery cycles within " + regras.janelaRecuperacaoS
                    + " s: the terminal is not recovering by itself.");
            return VereditoFiltroLogs.FAIL;
        }
        r.achados.add("WARNING: " + total + " recovery cycle(s) during the capture.");
        return VereditoFiltroLogs.WARNING;
    }

    // ALERTs de data_session separados por mais que a carência contam como quedas diferentes
    private static int contarQuedas(List<LogEvent> eventos, int carenciaS) {
        int quedas = 0;
        Long ultima = null;
        for (LogEvent e : eventos) {
            if (!ConjuntoRegrasLog.DATA_SESSION.equals(e.getCategoria()) || e.getSeveridade() != Severidade.ALERT) {
                continue;
            }
            Long t = e.getInstanteMs();
            if (t == null || ultima == null || t - ultima > carenciaS * 1000L) {
                quedas++;
            }
            if (t != null) {
                ultima = t;
            }
        }
        return quedas;
    }

    private static String causaProvavel(List<LogEvent> eventos) {
        for (String categoria : CADEIA_CAUSA) {
            for (LogEvent e : eventos) {
                if (categoria.equals(e.getCategoria()) && e.getSeveridade() == Severidade.ALERT) {
                    return TesteFiltroLogs.nomeCategoria(categoria) + " - " + e.getIdRegra() + " "
                            + e.getNomeExibicao() + (e.getHorario().isEmpty() ? "" : " at " + e.getHorario());
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ leitura

    public TesteFiltroLogs getTeste() {
        return teste;
    }

    public VereditoFiltroLogs getVeredito() {
        return veredito;
    }

    public List<LogEvent> getConsiderados() {
        return Collections.unmodifiableList(considerados);
    }

    public String getCausaProvavel() {
        return causaProvavel;
    }

    public int getQuedasSessao() {
        return quedasSessao;
    }

    public int getRecuperacoes() {
        return recuperacoes;
    }

    public Integer getCsqMinimo() {
        return csqMinimo;
    }

    public Double getCsqMedio() {
        return csqMedio;
    }

    public List<String> getAchados() {
        return Collections.unmodifiableList(achados);
    }

    // Texto do resumo, igual na tela e no histórico
    public String texto() {
        StringBuilder t = new StringBuilder();
        t.append("Test: ").append(teste).append('\n');
        t.append("Verdict: ").append(veredito).append('\n');
        t.append("Lines analyzed: ").append(linhasLidas).append('\n');
        if (causaProvavel != null) {
            t.append("Probable root cause: ").append(causaProvavel).append('\n');
        } else if (teste == TesteFiltroLogs.MONITORAMENTO_GERAL) {
            t.append("Probable root cause: none (no ALERT in modem/SIM, registration, data session or IP)\n");
        }
        for (String a : achados) {
            t.append(a).append('\n');
        }

        t.append('\n').append("Events by category (ALERT / WARNING / INFO):\n");
        if (porCategoria.isEmpty()) {
            t.append("  (no events)\n");
        }
        for (Map.Entry<String, int[]> e : porCategoria.entrySet()) {
            int[] c = e.getValue();
            t.append(String.format(Locale.US, "  %-22s %3d / %3d / %3d%n",
                    TesteFiltroLogs.nomeCategoria(e.getKey()), c[0], c[1], c[2]));
        }
        if (ignoradosAposQueda > 0) {
            t.append("  ").append(ignoradosAposQueda)
                    .append(" IP event(s) right after a session drop were not counted (consequence of the drop).\n");
        }

        t.append('\n');
        t.append("Signal (CSQ): ").append(csqMinimo == null ? "no readings"
                : "min " + csqMinimo + ", average " + String.format(Locale.US, "%.1f", csqMedio)).append('\n');
        t.append("Technology changes: ").append(trocasTecnologia.isEmpty() ? "none" : "").append('\n');
        for (String troca : trocasTecnologia) {
            t.append("  ").append(troca).append('\n');
        }
        t.append("Data session drops: ").append(quedasSessao).append('\n');
        if (teste == TesteFiltroLogs.AUTO_RECUPERACAO) {
            t.append("Recovery cycles: ").append(recuperacoes).append('\n');
        }
        return t.toString();
    }
}

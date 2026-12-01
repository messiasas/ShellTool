package avaliacao;

import model.ConjuntoRegrasLog;
import model.ConjuntoRegrasLog.EntradaTabela;
import model.ConjuntoRegrasLog.Ignorar;
import model.ConjuntoRegrasLog.Mascara;
import model.ConjuntoRegrasLog.Padrao;
import model.ConjuntoRegrasLog.Sequencia;
import model.ConjuntoRegrasLog.Valor;
import model.LogEvent;
import model.Severidade;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/* Motor do caderno Filter Logs: recebe UMA linha do logcat por vez e devolve os eventos que ela gerou.

Não depende de Telnet nem de Swing: o monitor ao vivo e o "Analyze file" usam o mesmo motor.
Não é thread-safe: cada captura usa a sua instância, sempre na mesma thread. */

public class MotorFiltroLogs {

    // "MM-DD HH:MM:SS.mmm" no início da linha (formato logcat -v time)
    private static final Pattern HORARIO = Pattern.compile("^(\\d{2})-(\\d{2})\\s+(\\d{2}):(\\d{2}):(\\d{2})\\.(\\d{3})\\b");
    // {1}, {cme:1}, {n}, {window}
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_]+:\\d+|\\d+|n|window)\\}");
    // Sinais de que a sessão de dados subiu durante a captura
    private static final String[] SESSAO_ATIVA = {"netif_up ppp", "WNET_STATE_PPP"};
    // Ano fixo (bissexto, aceita 02-29): o logcat não traz o ano e só importam as diferenças de tempo
    private static final int ANO_REFERENCIA = 2000;

    private static final String CSQ = "VAL-CSQ";
    private static final String COPS = "VAL-COPS";
    private static final String REG = "VAL-REG";

    private final ConjuntoRegrasLog regras;
    // Ao vivo começa com logcat -c: qualquer marcador de boot é reboot durante a captura
    private final boolean aoVivo;
    private final int maximoAntes;

    // ---- estado da leitura ----
    private final Deque<String> linhasAnteriores = new ArrayDeque<>();
    private final List<EsperaContexto> aguardandoDepois = new ArrayList<>();
    private long numeroLinha = 0;
    private Long ultimoInstante;
    private boolean houveEvento = false;
    private boolean houveBoot = false;

    // ---- estados zerados pelo marcador de boot ----
    private final Map<String, LogEvent> grupoAtual = new HashMap<>();
    private String estadoCsq;
    private Integer rankTecnologia;
    private String tecnologiaAtual;
    private boolean desregistrado = false;
    private final Map<String, String> statusRegistro = new LinkedHashMap<>();
    private final Map<String, Long> entradaPersistente = new HashMap<>();
    private final Map<String, Boolean> alertaPersistenteEmitido = new HashMap<>();
    private boolean vozSemDados = false;
    private final Map<String, EstadoSequencia> sequencias = new HashMap<>();
    private Long ultimoAlertaSessao;

    // ---- números para o resumo (não são zerados pelo boot) ----
    private int csqMinimo = Integer.MAX_VALUE;
    private long csqSoma = 0;
    private int csqLeituras = 0;
    private final List<String> trocasTecnologia = new ArrayList<>();
    private boolean sessaoSubiu = false;
    private int boots = 0;

    public MotorFiltroLogs(ConjuntoRegrasLog regras, boolean aoVivo) {
        this.regras = regras;
        this.aoVivo = aoVivo;
        int maior = regras.contextoAntes;
        for (Padrao p : regras.padroes) {
            if (p.contextoAntes != null) {
                maior = Math.max(maior, p.contextoAntes);
            }
        }
        maximoAntes = Math.max(0, maior);
    }

    public ConjuntoRegrasLog getRegras() {
        return regras;
    }

    // Aplica as máscaras (ICCID/IMEI/PAN...). Usado também pelo log bruto gravado no PC
    public String mascarar(String linha) {
        String r = linha;
        for (Mascara m : regras.mascaras) {
            r = m.padrao.matcher(r).replaceAll(m.substituto);
        }
        return r;
    }

    /* Processa uma linha e devolve os eventos novos.
    Um evento agrupado (group_seconds) que só ganhou +1 no contador volta na lista de novo, como o MESMO objeto:
    quem mostra os eventos deve atualizar a linha existente em vez de criar outra. */
    public List<LogEvent> processar(String linhaOriginal) {
        String semQuebra = tirarQuebras(linhaOriginal);
        if (semQuebra.trim().startsWith("#")) {
            return Collections.emptyList();
        }
        String linha = mascarar(semQuebra);
        numeroLinha++;

        String horario = "";
        Long instante = null;
        Matcher mh = HORARIO.matcher(linha);
        if (mh.find()) {
            instante = instanteDe(mh);
            if (instante != null) {
                horario = mh.group(0);
            }
        }
        boolean temHorario = instante != null;
        if (temHorario) {
            ultimoInstante = instante;
        } else {
            instante = ultimoInstante;
        }

        Linha atual = new Linha(linha, horario, instante, temHorario);
        List<LogEvent> eventos = new ArrayList<>();

        // Contexto "depois" dos eventos anteriores (inclui linhas ignoradas: elas fazem parte do log)
        completarContextoDepois(linha);

        if (contem(linha, SESSAO_ATIVA)) {
            sessaoSubiu = true;
        }

        verificarPersistentes(atual, eventos);

        if (!casaAlgum(linha)) {
            guardarComoAnterior(linha);
            registrarEspera(eventos);
            return eventos;
        }

        for (Pattern boot : regras.marcadoresBoot) {
            if (boot.matcher(linha).find()) {
                tratarBoot(atual, eventos);
                break;
            }
        }
        for (Padrao p : regras.padroes) {
            Matcher m = p.padrao.matcher(linha);
            if (m.find()) {
                LogEvent e = aplicarPadrao(p, m, atual);
                if (e != null) {
                    eventos.add(e);
                }
            }
        }
        for (Valor v : regras.valores) {
            Matcher m = v.padrao.matcher(linha);
            if (m.find()) {
                aplicarValor(v, m, atual, eventos);
            }
        }
        for (Sequencia s : regras.sequencias) {
            aplicarSequencia(s, atual, eventos);
        }

        guardarComoAnterior(linha);
        registrarEspera(eventos);
        return eventos;
    }

    // ------------------------------------------------------------------ linhas e contexto

    private static String tirarQuebras(String linha) {
        int fim = linha.length();
        while (fim > 0 && (linha.charAt(fim - 1) == '\r' || linha.charAt(fim - 1) == '\n')) {
            fim--;
        }
        return linha.substring(0, fim).replace("\r", "");
    }

    // false = linha ignorada (regra "ignore")
    private boolean casaAlgum(String linha) {
        for (Ignorar i : regras.ignorar) {
            if (i.padrao.matcher(linha).find()) {
                return false;
            }
        }
        return true;
    }

    private static Long instanteDe(Matcher m) {
        try {
            LocalDateTime t = LocalDateTime.of(ANO_REFERENCIA, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)),
                    Integer.parseInt(m.group(6)) * 1_000_000);
            return t.toInstant(ZoneOffset.UTC).toEpochMilli();
        } catch (DateTimeException | NumberFormatException e) {
            return null;
        }
    }

    private void guardarComoAnterior(String linha) {
        if (maximoAntes == 0) {
            return;
        }
        linhasAnteriores.addLast(linha);
        while (linhasAnteriores.size() > maximoAntes) {
            linhasAnteriores.removeFirst();
        }
    }

    private List<String> anteriores(int quantidade) {
        List<String> todas = new ArrayList<>(linhasAnteriores);
        int n = Math.max(0, Math.min(quantidade, todas.size()));
        return todas.subList(todas.size() - n, todas.size());
    }

    private void completarContextoDepois(String linha) {
        Iterator<EsperaContexto> it = aguardandoDepois.iterator();
        while (it.hasNext()) {
            EsperaContexto e = it.next();
            e.evento.adicionarContextoDepois(linha);
            if (--e.faltam <= 0) {
                it.remove();
            }
        }
    }

    // Eventos novos desta linha passam a receber as próximas linhas como contexto "depois"
    private void registrarEspera(List<LogEvent> eventos) {
        for (LogEvent e : eventos) {
            Integer depois = contextoDepoisPendente.remove(e);
            if (depois != null && depois > 0) {
                aguardandoDepois.add(new EsperaContexto(e, depois));
            }
        }
    }

    // Quantas linhas "depois" cada evento recém-criado ainda quer (preenchido em criarEvento)
    private final Map<LogEvent, Integer> contextoDepoisPendente = new java.util.IdentityHashMap<>();

    private LogEvent criarEvento(Severidade sev, String id, String nome, String categoria, Linha l,
                                 String acao, boolean confirmada, boolean recuperacao,
                                 int antes, int depois) {
        boolean consequencia = false;
        if (ConjuntoRegrasLog.IP_CONNECTIVITY.equals(categoria) && l.instante != null && ultimoAlertaSessao != null
                && l.instante - ultimoAlertaSessao <= regras.carenciaIpAposQuedaS * 1000L) {
            consequencia = true;
        }
        if (ConjuntoRegrasLog.DATA_SESSION.equals(categoria) && sev == Severidade.ALERT && l.instante != null) {
            ultimoAlertaSessao = l.instante;
        }
        LogEvent e = new LogEvent(sev, id, nome, categoria, l.horario, l.instante, numeroLinha, l.texto,
                anteriores(antes), acao, !confirmada, recuperacao, consequencia);
        contextoDepoisPendente.put(e, depois);
        houveEvento = true;
        return e;
    }

    private LogEvent criarEvento(Severidade sev, String id, String nome, String categoria, Linha l,
                                 String acao, boolean confirmada) {
        return criarEvento(sev, id, nome, categoria, l, acao, confirmada, false,
                regras.contextoAntes, regras.contextoDepois);
    }

    // ------------------------------------------------------------------ boot

    private void tratarBoot(Linha l, List<LogEvent> eventos) {
        boolean noMeio = aoVivo || houveBoot || houveEvento;
        houveBoot = true;
        boots++;
        zerarEstados();
        if (noMeio) {
            eventos.add(criarEvento(Severidade.WARNING, "BOOT", "Boot detected", ConjuntoRegrasLog.SYSTEM_STABILITY, l,
                    "Terminal (or the payment app) restarted during the capture. All states were reset.", true));
        } else {
            eventos.add(criarEvento(Severidade.INFO, "BOOT", "Boot detected", ConjuntoRegrasLog.SYSTEM_STABILITY, l,
                    "Start of a boot in the log. All states were reset.", true));
        }
    }

    private void zerarEstados() {
        grupoAtual.clear();
        estadoCsq = null;
        rankTecnologia = null;
        tecnologiaAtual = null;
        desregistrado = false;
        statusRegistro.clear();
        entradaPersistente.clear();
        alertaPersistenteEmitido.clear();
        vozSemDados = false;
        sequencias.clear();
        ultimoAlertaSessao = null;
    }

    // ------------------------------------------------------------------ patterns

    private LogEvent aplicarPadrao(Padrao p, Matcher m, Linha l) {
        Severidade sev = p.severidade;
        if (sev == null) {
            String codigo = m.groupCount() >= 1 ? m.group(1) : null;
            EntradaTabela entrada = entradaComPadrao(p.tabelaSeveridade, codigo);
            String texto = entrada == null ? null : entrada.severidade;
            if ("IGNORE".equals(texto)) {
                return null;
            }
            sev = Severidade.deTexto(texto);
            if (sev == null) {
                sev = Severidade.WARNING;
            }
        }

        if (p.agruparSegundos > 0) {
            LogEvent anterior = grupoAtual.get(p.id);
            if (anterior != null && anterior.getInstanteMs() != null && l.instante != null
                    && l.instante - anterior.getInstanteMs() <= p.agruparSegundos * 1000L) {
                anterior.incrementarContador();
                return anterior;
            }
        }

        String acao = substituir(p.acao, m, null, null);
        int antes = p.contextoAntes != null ? p.contextoAntes : regras.contextoAntes;
        int depois = p.contextoDepois != null ? p.contextoDepois : regras.contextoDepois;
        LogEvent e = criarEvento(sev, p.id, p.nome, p.categoria, l, acao, p.confirmada, p.contaRecuperacao,
                antes, depois);
        if (p.agruparSegundos > 0) {
            grupoAtual.put(p.id, e);
        }
        return e;
    }

    // Código não mapeado usa a entrada "default" da tabela
    private EntradaTabela entradaComPadrao(String tabela, String codigo) {
        EntradaTabela e = regras.consultar(tabela, codigo);
        return e != null ? e : regras.consultar(tabela, "default");
    }

    private String substituir(String acao, Matcher m, String n, String janela) {
        Matcher ph = PLACEHOLDER.matcher(acao);
        StringBuilder sb = new StringBuilder();
        while (ph.find()) {
            String chave = ph.group(1);
            String valor;
            if (chave.equals("n")) {
                valor = n == null ? ph.group(0) : n;
            } else if (chave.equals("window")) {
                valor = janela == null ? ph.group(0) : janela;
            } else if (chave.contains(":")) {
                String[] partes = chave.split(":");
                String codigo = grupo(m, Integer.parseInt(partes[1]));
                EntradaTabela e = entradaComPadrao(partes[0], codigo);
                valor = e == null ? "unknown" : e.texto;
            } else {
                valor = grupo(m, Integer.parseInt(chave));
            }
            ph.appendReplacement(sb, Matcher.quoteReplacement(valor));
        }
        ph.appendTail(sb);
        return sb.toString();
    }

    private static String grupo(Matcher m, int g) {
        if (m == null || g > m.groupCount()) {
            return "";
        }
        String v = m.group(g);
        return v == null ? "" : v.trim();
    }

    // ------------------------------------------------------------------ values

    private void aplicarValor(Valor v, Matcher m, Linha l, List<LogEvent> eventos) {
        switch (v.id) {
            case CSQ:
                valorCsq(v, m, l, eventos);
                break;
            case COPS:
                valorCops(v, m, l, eventos);
                break;
            case REG:
                valorRegistro(v, m, l, eventos);
                break;
            default:
                // Regra de valor sem tratamento próprio: não há estado a comparar
                break;
        }
    }

    private void valorCsq(Valor v, Matcher m, Linha l, List<LogEvent> eventos) {
        int rssi;
        try {
            rssi = Integer.parseInt(m.group(1));
        } catch (RuntimeException e) {
            return;
        }
        // 99 = "não detectável": fica fora do mínimo/média
        if (rssi != 99) {
            csqMinimo = Math.min(csqMinimo, rssi);
            csqSoma += rssi;
            csqLeituras++;
        }

        String novo;
        if (v.semSinal.contains(rssi)) {
            novo = "NONE";
        } else if (rssi <= regras.limiteCsqFraco) {
            novo = "WEAK";
        } else {
            novo = "NORMAL";
        }
        String anterior = estadoCsq;
        estadoCsq = novo;
        if (novo.equals(anterior) || (anterior == null && novo.equals("NORMAL"))) {
            return;
        }
        switch (novo) {
            case "NONE":
                eventos.add(criarEvento(Severidade.WARNING, v.id, "No signal", v.categoria, l,
                        "CSQ " + rssi + ": modem reports no signal.", v.confirmada));
                break;
            case "WEAK":
                eventos.add(criarEvento(Severidade.WARNING, v.id, "Weak signal", v.categoria, l,
                        "CSQ " + rssi + " (weak threshold: " + regras.limiteCsqFraco + ").", v.confirmada));
                break;
            default:
                eventos.add(criarEvento(Severidade.INFO, v.id, "Signal back to normal", v.categoria, l,
                        "CSQ " + rssi + ".", v.confirmada));
                break;
        }
    }

    private void valorCops(Valor v, Matcher m, Linha l, List<LogEvent> eventos) {
        String modo = grupo(m, 1);
        String operadora = grupo(m, 2);
        String act = grupo(m, 3);

        if (act.isEmpty()) {
            // "+COPS: 2" sem operadora = desregistrado manualmente da rede
            if (modo.equals("2") && !desregistrado) {
                desregistrado = true;
                rankTecnologia = null;
                eventos.add(criarEvento(Severidade.WARNING, v.id, "Deregistered", v.categoria, l,
                        "+COPS: 2 without operator: modem is deregistered from the network.", v.confirmada));
            }
            return;
        }

        EntradaTabela rank = regras.consultar("act_rank", act);
        EntradaTabela nomeAct = regras.consultar("act", act);
        String tecnologia = nomeAct == null ? "AcT " + act : nomeAct.texto;
        Integer novoRank = null;
        try {
            novoRank = rank == null ? null : Integer.valueOf(rank.texto.trim());
        } catch (NumberFormatException ignorado) {
            // rank inválido na tabela: trata como desconhecido
        }
        String quem = operadora.isEmpty() ? "" : " (" + operadora + ")";

        boolean voltou = desregistrado;
        desregistrado = false;
        Integer rankAnterior = rankTecnologia;
        String tecnologiaAnterior = tecnologiaAtual;
        rankTecnologia = novoRank;
        tecnologiaAtual = tecnologia;

        if (tecnologiaAnterior != null && !tecnologiaAnterior.equals(tecnologia)) {
            trocasTecnologia.add((l.horario.isEmpty() ? "" : l.horario + " ") + tecnologiaAnterior + " -> " + tecnologia);
        }
        if (voltou) {
            eventos.add(criarEvento(Severidade.INFO, v.id, "Registered again", v.categoria, l,
                    "Operator back: " + tecnologia + quem + ".", v.confirmada));
            return;
        }
        if (rankAnterior == null || novoRank == null || novoRank.equals(rankAnterior)) {
            return;
        }
        if (novoRank < rankAnterior) {
            eventos.add(criarEvento(Severidade.WARNING, v.id, "Technology downgrade", v.categoria, l,
                    tecnologiaAnterior + " -> " + tecnologia + quem + ".", v.confirmada));
        } else {
            eventos.add(criarEvento(Severidade.INFO, v.id, "Technology upgrade", v.categoria, l,
                    tecnologiaAnterior + " -> " + tecnologia + quem + ".", v.confirmada));
        }
    }

    private void valorRegistro(Valor v, Matcher m, Linha l, List<LogEvent> eventos) {
        String tipo = grupo(m, 1);
        String status = grupo(m, 2);
        if (tipo.isEmpty()) {
            tipo = grupo(m, 3);
            status = grupo(m, 4);
        }
        if (tipo.isEmpty() || status.isEmpty()) {
            return;
        }
        String anterior = statusRegistro.put(tipo, status);
        if (status.equals(anterior)) {
            return;
        }

        EntradaTabela entrada = regras.consultar("reg_status", status);
        String texto = entrada == null ? "status " + status : entrada.texto;
        String sev = entrada == null || entrada.severidade == null ? "WARNING" : entrada.severidade;
        String descricao = tipo + ": " + texto + " (" + status + ")";

        entradaPersistente.remove(tipo);
        alertaPersistenteEmitido.remove(tipo);

        switch (sev) {
            case "OK":
                if (anterior != null) {
                    eventos.add(criarEvento(Severidade.INFO, v.id, tipo + " registered", v.categoria, l,
                            descricao + ".", v.confirmada));
                }
                break;
            case "ALERT_IF_PERSISTENT":
                if (l.instante != null) {
                    entradaPersistente.put(tipo, l.instante);
                }
                eventos.add(criarEvento(Severidade.WARNING, v.id, tipo + " not registered", v.categoria, l,
                        descricao + ". Becomes ALERT if it lasts more than " + regras.tempoLimiteRegistroS + " s.",
                        v.confirmada));
                break;
            case "IGNORE":
                break;
            default:
                Severidade s = Severidade.deTexto(sev);
                eventos.add(criarEvento(s == null ? Severidade.WARNING : s, v.id, tipo + " registration problem",
                        v.categoria, l, descricao + ".", v.confirmada));
                break;
        }
        verificarVozSemDados(v, l, eventos);
    }

    // CREG registrado e nenhum registro de dados (CGREG/CEREG) registrado, com pelo menos um deles em 0
    private void verificarVozSemDados(Valor v, Linha l, List<LogEvent> eventos) {
        boolean voz = registrado(statusRegistro.get("CREG"));
        String cgreg = statusRegistro.get("CGREG");
        String cereg = statusRegistro.get("CEREG");
        boolean dados = registrado(cgreg) || registrado(cereg);
        boolean agora = voz && !dados && ("0".equals(cgreg) || "0".equals(cereg));
        if (agora && !vozSemDados) {
            eventos.add(criarEvento(Severidade.WARNING, v.id, "Voice only, no data", v.categoria, l,
                    "CREG registered but " + (("0".equals(cgreg)) ? "CGREG" : "CEREG")
                            + " = 0: voice works, data does not.", v.confirmada));
        }
        vozSemDados = agora;
    }

    private static boolean registrado(String status) {
        return "1".equals(status) || "5".equals(status);
    }

    private void verificarPersistentes(Linha l, List<LogEvent> eventos) {
        if (l.instante == null || entradaPersistente.isEmpty()) {
            return;
        }
        Valor regra = regraValor(REG);
        for (Map.Entry<String, Long> e : entradaPersistente.entrySet()) {
            String tipo = e.getKey();
            if (Boolean.TRUE.equals(alertaPersistenteEmitido.get(tipo))) {
                continue;
            }
            long segundos = (l.instante - e.getValue()) / 1000;
            if (segundos > regras.tempoLimiteRegistroS) {
                alertaPersistenteEmitido.put(tipo, true);
                String status = statusRegistro.get(tipo);
                EntradaTabela entrada = regras.consultar("reg_status", status);
                String texto = entrada == null ? "status " + status : entrada.texto;
                eventos.add(criarEvento(Severidade.ALERT, REG, tipo + " not registered (persistent)",
                        regra == null ? ConjuntoRegrasLog.REGISTRATION : regra.categoria, l,
                        tipo + ": " + texto + " (" + status + ") for more than " + regras.tempoLimiteRegistroS + " s.",
                        regra == null || regra.confirmada));
            }
        }
    }

    private Valor regraValor(String id) {
        for (Valor v : regras.valores) {
            if (v.id.equals(id)) {
                return v;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ sequences

    private void aplicarSequencia(Sequencia s, Linha l, List<LogEvent> eventos) {
        EstadoSequencia est = sequencias.computeIfAbsent(s.id, k -> new EstadoSequencia());
        if (s.reinicio != null && s.reinicio.matcher(l.texto).find()) {
            est.ocorrencias.clear();
            est.emitida = false;
            return;
        }
        if (!s.inicio.matcher(l.texto).find()) {
            return;
        }
        est.ocorrencias.addLast(new long[]{l.temHorario ? l.instante : -1, numeroLinha});

        // Janela por tempo quando a linha tem horário; senão por número de linhas
        boolean porTempo = l.temHorario && s.janelaS > 0;
        String janela;
        if (porTempo) {
            long limite = l.instante - s.janelaS * 1000L;
            est.ocorrencias.removeIf(o -> o[0] < 0 || o[0] < limite);
            janela = s.janelaS + " s";
        } else {
            int linhas = s.janelaLinhas > 0 ? s.janelaLinhas : Integer.MAX_VALUE;
            long limite = numeroLinha - linhas;
            est.ocorrencias.removeIf(o -> o[1] <= limite);
            janela = (s.janelaLinhas > 0 ? s.janelaLinhas : 0) + " lines";
        }

        int n = est.ocorrencias.size();
        if (n < s.minimo) {
            est.emitida = false;
            return;
        }
        if (est.emitida) {
            return;
        }
        est.emitida = true;
        eventos.add(criarEvento(s.severidade, s.id, s.nome, s.categoria, l,
                substituir(s.acao, null, String.valueOf(n), janela), s.confirmada));
    }

    // ------------------------------------------------------------------ dados para o resumo

    public Integer getCsqMinimo() {
        return csqLeituras == 0 ? null : csqMinimo;
    }

    public Double getCsqMedio() {
        return csqLeituras == 0 ? null : (double) csqSoma / csqLeituras;
    }

    public int getCsqLeituras() {
        return csqLeituras;
    }

    public List<String> getTrocasTecnologia() {
        return Collections.unmodifiableList(trocasTecnologia);
    }

    public boolean isSessaoSubiu() {
        return sessaoSubiu;
    }

    public long getLinhasLidas() {
        return numeroLinha;
    }

    public int getBoots() {
        return boots;
    }

    private static boolean contem(String linha, String[] trechos) {
        for (String t : trechos) {
            if (linha.contains(t)) {
                return true;
            }
        }
        return false;
    }

    private static class Linha {
        final String texto;
        final String horario;
        // horário desta linha ou, se ela não tem, o último visto
        final Long instante;
        final boolean temHorario;

        Linha(String texto, String horario, Long instante, boolean temHorario) {
            this.texto = texto;
            this.horario = horario;
            this.instante = instante;
            this.temHorario = temHorario;
        }
    }

    private static class EsperaContexto {
        final LogEvent evento;
        int faltam;

        EsperaContexto(LogEvent evento, int faltam) {
            this.evento = evento;
            this.faltam = faltam;
        }
    }

    private static class EstadoSequencia {
        // {instante ou -1, número da linha}
        final Deque<long[]> ocorrencias = new ArrayDeque<>();
        boolean emitida = false;
    }
}

package model;

import java.util.ArrayList;
import java.util.List;

/* Um aviso do caderno Filter Logs: uma regra casou com uma linha do logcat.
O motor cria o evento numa thread de fundo e a tela o lê na EDT. Por isso o que muda depois
de criado (linhas de contexto "depois" e o contador de repetições) é protegido por synchronized. */
public class LogEvent {

    private final Severidade severidade;
    private final String idRegra;
    private final String nomeRegra;
    private final String categoria;
    // Horário como aparece no log (MM-DD HH:MM:SS.mmm); vazio se a linha não tinha
    private final String horario;
    // Instante em ms usado para janelas de tempo; null se não houve horário no log até aqui
    private final Long instanteMs;
    private final long numeroLinha;
    private final String linha;
    private final String acao;
    private final boolean naoConfirmada;
    private final boolean contaRecuperacao;
    // Evento de IP ocorrido logo após uma queda da sessão de dados (consequência, não causa)
    private final boolean consequenciaQueda;

    private final List<String> contexto = new ArrayList<>();
    private final int indiceLinha;
    private int contador = 1;

    public LogEvent(Severidade severidade, String idRegra, String nomeRegra, String categoria,
                    String horario, Long instanteMs, long numeroLinha, String linha,
                    List<String> antes, String acao, boolean naoConfirmada,
                    boolean contaRecuperacao, boolean consequenciaQueda) {
        this.severidade = severidade;
        this.idRegra = idRegra;
        this.nomeRegra = nomeRegra;
        this.categoria = categoria;
        this.horario = horario == null ? "" : horario;
        this.instanteMs = instanteMs;
        this.numeroLinha = numeroLinha;
        this.linha = linha;
        this.acao = acao;
        this.naoConfirmada = naoConfirmada;
        this.contaRecuperacao = contaRecuperacao;
        this.consequenciaQueda = consequenciaQueda;
        contexto.addAll(antes);
        indiceLinha = contexto.size();
        contexto.add(linha);
    }

    public Severidade getSeveridade() {
        return severidade;
    }

    public String getIdRegra() {
        return idRegra;
    }

    public String getNomeRegra() {
        return nomeRegra;
    }

    // Nome como aparece na tela: regras ainda não confirmadas pela engenharia levam a marca
    public String getNomeExibicao() {
        return naoConfirmada ? nomeRegra + " (unconfirmed)" : nomeRegra;
    }

    public String getCategoria() {
        return categoria;
    }

    public String getHorario() {
        return horario;
    }

    public Long getInstanteMs() {
        return instanteMs;
    }

    public long getNumeroLinha() {
        return numeroLinha;
    }

    public String getLinha() {
        return linha;
    }

    public String getAcao() {
        return acao;
    }

    public boolean isNaoConfirmada() {
        return naoConfirmada;
    }

    public boolean isContaRecuperacao() {
        return contaRecuperacao;
    }

    public boolean isConsequenciaQueda() {
        return consequenciaQueda;
    }

    public synchronized int getContador() {
        return contador;
    }

    public synchronized void incrementarContador() {
        contador++;
    }

    public synchronized void adicionarContextoDepois(String linhaDepois) {
        contexto.add(linhaDepois);
    }

    public synchronized List<String> getContexto() {
        return new ArrayList<>(contexto);
    }

    // Posição da própria linha do evento dentro de getContexto()
    public int getIndiceLinha() {
        return indiceLinha;
    }

    @Override
    public String toString() {
        int n = getContador();
        return (horario.isEmpty() ? "" : horario + " ") + severidade + " [" + categoria + "] "
                + idRegra + " " + getNomeExibicao() + (n > 1 ? " (x" + n + ")" : "") + ": " + acao;
    }
}

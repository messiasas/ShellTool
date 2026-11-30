package model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/* Regras do caderno Filter Logs já lidas e validadas (persistencia.LeitorRegrasLog monta este objeto).
Não depende de Gson: o motor (avaliacao) só enxerga estas classes. */
public class ConjuntoRegrasLog {

    // Categorias conhecidas, na ordem da cadeia de causa provável (as três primeiras não entram na cadeia)
    public static final String SYSTEM_STABILITY = "system_stability";
    public static final String MODEM_SIM = "modem_sim";
    public static final String REGISTRATION = "registration";
    public static final String SIGNAL = "signal";
    public static final String DATA_SESSION = "data_session";
    public static final String IP_CONNECTIVITY = "ip_connectivity";
    public static final String AUTO_RECOVERY = "auto_recovery";

    public String versao = "";

    // thresholds (valores padrão se o arquivo não trouxer)
    public int tempoLimiteRegistroS = 60;
    public int limiteCsqFraco = 14;
    public int carenciaIpAposQuedaS = 30;
    public int ciclosRecuperacaoFalha = 3;
    public int janelaRecuperacaoS = 600;

    public int contextoAntes = 5;
    public int contextoDepois = 5;

    public final List<Mascara> mascaras = new ArrayList<>();
    public final List<Pattern> marcadoresBoot = new ArrayList<>();
    public final List<Ignorar> ignorar = new ArrayList<>();
    public final List<Padrao> padroes = new ArrayList<>();
    public final List<Valor> valores = new ArrayList<>();
    public final List<Sequencia> sequencias = new ArrayList<>();
    // tables.<nome>.<código>
    public final Map<String, Map<String, EntradaTabela>> tabelas = new HashMap<>();

    // Mensagens (em inglês) sobre regras descartadas ou valores inválidos no arquivo
    public final List<String> problemas = new ArrayList<>();

    public EntradaTabela consultar(String tabela, String codigo) {
        Map<String, EntradaTabela> t = tabelas.get(tabela);
        return (t == null || codigo == null) ? null : t.get(codigo);
    }

    public static class Mascara {
        public final String nome;
        public final Pattern padrao;
        public final String substituto;

        public Mascara(String nome, Pattern padrao, String substituto) {
            this.nome = nome;
            this.padrao = padrao;
            this.substituto = substituto;
        }
    }

    public static class Ignorar {
        public final String id;
        public final Pattern padrao;

        public Ignorar(String id, Pattern padrao) {
            this.id = id;
            this.padrao = padrao;
        }
    }

    // Campos comuns a padrões, valores e sequências
    public abstract static class RegraBase {
        public String id;
        public String categoria;
        public String nome;
        public boolean confirmada = true;
    }

    public static class Padrao extends RegraBase {
        public Pattern padrao;
        // severidade fixa, ou null quando vem de severity_by_code
        public Severidade severidade;
        public String tabelaSeveridade;
        // null = usa default_context
        public Integer contextoAntes;
        public Integer contextoDepois;
        public int agruparSegundos;
        public boolean contaRecuperacao;
        public String acao = "";
    }

    public static class Valor extends RegraBase {
        public Pattern padrao;
        // VAL-CSQ: valores de rssi que significam "sem sinal"
        public Set<Integer> semSinal = Set.of();
    }

    public static class Sequencia extends RegraBase {
        public Pattern inicio;
        public Pattern reinicio;
        public int janelaS;
        public int janelaLinhas;
        public int minimo;
        public Severidade severidade;
        public String acao = "";
    }

    // Uma entrada de tabela: texto e, nas tabelas que têm, a severidade (ALERT, IGNORE, OK, ALERT_IF_PERSISTENT...)
    public static class EntradaTabela {
        public final String texto;
        public final String severidade;

        public EntradaTabela(String texto, String severidade) {
            this.texto = texto;
            this.severidade = severidade;
        }
    }
}

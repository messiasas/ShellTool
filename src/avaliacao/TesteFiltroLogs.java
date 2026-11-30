package avaliacao;

import model.ConjuntoRegrasLog;
import model.LogEvent;

// Os 8 testes do caderno Filter Logs. Cada um olha só os eventos da sua categoria
public enum TesteFiltroLogs {

    MONITORAMENTO_GERAL("General Monitoring", null),
    ESTABILIDADE_SISTEMA("System Stability", ConjuntoRegrasLog.SYSTEM_STABILITY),
    MODEM_SIM("Modem & SIM", ConjuntoRegrasLog.MODEM_SIM),
    REGISTRO_REDE("Network Registration", ConjuntoRegrasLog.REGISTRATION),
    SINAL_TECNOLOGIA("Signal & Technology", ConjuntoRegrasLog.SIGNAL),
    SESSAO_DADOS("Data Session", ConjuntoRegrasLog.DATA_SESSION),
    CONECTIVIDADE_IP("IP Connectivity", ConjuntoRegrasLog.IP_CONNECTIVITY),
    AUTO_RECUPERACAO("Auto Recovery", null);

    private final String rotulo;
    private final String categoria;

    TesteFiltroLogs(String rotulo, String categoria) {
        this.rotulo = rotulo;
        this.categoria = categoria;
    }

    public String getCategoria() {
        return categoria;
    }

    public boolean inclui(LogEvent e) {
        if (this == MONITORAMENTO_GERAL) {
            return true;
        }
        if (this == AUTO_RECUPERACAO) {
            return e.isContaRecuperacao();
        }
        return categoria.equals(e.getCategoria());
    }

    // Nome de exibição de uma categoria do JSON (categorias desconhecidas aparecem como estão)
    public static String nomeCategoria(String categoria) {
        for (TesteFiltroLogs t : values()) {
            if (t.categoria != null && t.categoria.equals(categoria)) {
                return t.rotulo;
            }
        }
        return ConjuntoRegrasLog.AUTO_RECOVERY.equals(categoria) ? AUTO_RECUPERACAO.rotulo : categoria;
    }

    @Override
    public String toString() {
        return rotulo;
    }
}

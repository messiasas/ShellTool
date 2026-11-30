package avaliacao;

import java.awt.Color;

// Veredito de um teste do Filter Logs: FAIL se houver ALERT, WARNING se houver WARNING, senão PASS
public enum VereditoFiltroLogs {

    PASS("PASS", new Color(46, 125, 50)),
    WARNING("WARNING", new Color(230, 120, 0)),
    FAIL("FAIL", new Color(198, 40, 40));

    private final String rotulo;
    private final Color cor;

    VereditoFiltroLogs(String rotulo, Color cor) {
        this.rotulo = rotulo;
        this.cor = cor;
    }

    public Color getCor() {
        return cor;
    }

    public VereditoFiltroLogs pior(VereditoFiltroLogs outro) {
        return outro.ordinal() > ordinal() ? outro : this;
    }

    @Override
    public String toString() {
        return rotulo;
    }
}

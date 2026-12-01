package model;

/* Severidade de um evento do caderno Filter Logs. O nome do enum é o mesmo texto usado no JSON de regras
Esse é o texto que aparece na coluna severidade da tabela*/
public enum Severidade {

    ALERT("ALERT"),
    WARNING("WARNING"),
    INFO("INFO");

    private final String rotulo;

    Severidade(String rotulo) {
        this.rotulo = rotulo;
    }

    // esse metodo abaixo faz ponto com o JSON, se o que for inserido no JSON nao existir nessa classe, devolve erro
    public static Severidade deTexto(String texto) {
        if (texto == null) {
            return null;
        }
        for (Severidade s : values()) {
            if (s.name().equalsIgnoreCase(texto.trim())) {
                return s;
            }
        }
        return null;
    }

    @Override
    public String toString() {
        return rotulo;
    }
}

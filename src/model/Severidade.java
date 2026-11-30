package model;

// Severidade de um evento do caderno Filter Logs. O nome do enum é o mesmo texto usado no JSON de regras
public enum Severidade {

    ALERT("ALERT"),
    WARNING("WARNING"),
    INFO("INFO");

    private final String rotulo;

    Severidade(String rotulo) {
        this.rotulo = rotulo;
    }

    // Texto do JSON para o enum; null se o texto não for uma severidade de evento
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

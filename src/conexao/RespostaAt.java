package conexao;

import java.util.Locale;

/*

A resposta do modem não chega inteira de uma vez, e sim em pedaços.
Essa classe vai juntando esses pedaços e entrega só a resposta útil, já limpa.

AvaliadorResultado usa para decidir se o comando deu certo ou não

exemplo:
Chega da porta:   "AT+CSQ\r\r\n+CSQ: 18,9" ... "\r\n\r\nOK\r\n"
Sai da RespostaAt: "+CSQ: 18,9\nOK\n"   → terminou() = true

*/
public class RespostaAt {

    private final String comandoEnviado;
    private final StringBuilder pendente = new StringBuilder();
    private boolean viuConteudo = false;
    private boolean terminou = false;

    public RespostaAt(String comandoEnviado) {
        this.comandoEnviado = comandoEnviado.trim();
    }

    public static boolean ehLinhaFinal(String linha) {
        String l = linha.trim().toUpperCase(Locale.ROOT);
        return l.equals("OK") || l.equals("ERROR")
                || l.startsWith("+CME ERROR") || l.startsWith("+CMS ERROR");
    }

    // Devolve só as linhas completas já limpas; o que vier depois da linha final é ignorado
    public String receber(String pedaco) {
        StringBuilder liberado = new StringBuilder();
        for (int i = 0; i < pedaco.length() && !terminou; i++) {
            char c = pedaco.charAt(i);
            if (c == '\r' || c == '\n') {
                tratarLinha(pendente.toString(), liberado);
                pendente.setLength(0);
            } else {
                pendente.append(c);
            }
        }
        return liberado.toString();
    }

    // Linha final sem quebra (tempo esgotado no meio): entrega o resto como está
    public String finalizar() {
        StringBuilder liberado = new StringBuilder();
        if (!terminou) {
            tratarLinha(pendente.toString(), liberado);
        }
        pendente.setLength(0);
        return liberado.toString();
    }

    public boolean terminou() {
        return terminou;
    }

    private void tratarLinha(String linha, StringBuilder liberado) {
        String limpa = linha.trim();
        if (limpa.isEmpty()) {
            return;
        }
        // O eco só pode ser a primeira linha; depois disso um texto igual ao comando é resposta
        if (!viuConteudo && limpa.equalsIgnoreCase(comandoEnviado)) {
            viuConteudo = true;
            return;
        }
        viuConteudo = true;
        liberado.append(limpa).append('\n');
        if (ehLinhaFinal(limpa)) {
            terminou = true;
        }
    }
}

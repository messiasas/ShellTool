package conexao;

/*A classe só monta texto. Ela não abre conexão nem envia nada; quem envia é o TelaPrincipal,
pelo Telnet ou pelo adb. Ela transforma um comando AT, por exemplo AT+CSQ, numa linha de shell que roda dentro do terminal*/
public class MontadorComandoAT {

    public static final String PORTA_AT = "/dev/mux1";

    //atalho para a versão abaixo, usando a porta padrão.
    public static String montarLinha(String comandoAt, int esperaSegundos) {
        return montarLinha(comandoAt, esperaSegundos, PORTA_AT);
    }

    /*
    * Começa a "escutar" a porta, para ler a resposta do modem.
    * Espera 1 segundo.
    * Escreve o comando AT na porta (com \r no final, que é o "Enter" do modem).
    * Espera alguns segundos pela resposta.
    * Para de escutar.
    * */
    public static String montarLinha(String comandoAt, int esperaSegundos, String porta) {
        return "(cat " + porta + " & PID=$!; sleep 1; echo -e \""
                + escaparAspas(comandoAt.trim()) + "\\r\" > " + porta + "; sleep " + esperaSegundos + "; kill $PID)";
    }

    // Coloca a linha dentro de su -c '...' para rodar como root
    public static String envolverEmSu(String linha) {
        return "su -c '" + linha.replace("'", "'\\''") + "'";
    }

    // Atalho para a versão abaixo, usando a porta padrão.
    public static String textoExibicao(String comandoAt) {
        return textoExibicao(comandoAt, PORTA_AT);
    }

    //Só gera um texto amigável para mostrar na tela, como AT+CSQ (via /dev/mux1)
    public static String textoExibicao(String comandoAt, String porta) {
        return comandoAt.trim() + " (via " + porta + ")";
    }

   /*rotege caracteres especiais (\, ", $, `) colocando uma barra antes.
    Assim o shell trata esses caracteres como texto normal e não tenta interpretá-los.
    Isso garante que o comando AT chegue ao modem exatamente como foi escrito.*/
    private static String escaparAspas(String texto) {
        StringBuilder sb = new StringBuilder();
        for (char c : texto.toCharArray()) {
            if (c == '\\' || c == '"' || c == '$' || c == '`') {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }
}

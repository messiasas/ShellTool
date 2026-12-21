package persistencia;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

//lê o arquivo config.txt (formato chave=valor) e oferece os valores para o resto do programa

/*o congif.txt serve para a ferramenta saber qual comando usar, se for diferente, o usuario podera configurar manualmente*/
public class Configuracao {

    private static final String PADRAO_ADB = "adb";
    private static final String PADRAO_PORTA_AT = "";
    private static final String PADRAO_SU = "no";
    private static final String PADRAO_CMD_SN = "getprop ro.serialno";
    private static final String PADRAO_CMD_PN = "getprop ro.fac.pn";
    private static final String PADRAO_MODO_AT_ANDROID = "serial";
    private static final String PADRAO_PORTA_SERIAL_AT = "";
    private static final String PADRAO_BAUD_SERIAL_AT = "115200";
    private static final String PADRAO_RAW_LOG_KEEP = "on_failure";
    private static final String PADRAO_RAW_LOG_RETENTION_DAYS = "30";

    // Valores aceitos em raw_log_keep (Filter Logs)
    public static final String RAW_LOG_ON_FAILURE = "on_failure";
    public static final String RAW_LOG_ALWAYS = "always";
    public static final String RAW_LOG_NEVER = "never";

    private final Path arquivo;

    //mapa das chaves para entender o chave=valor
    private final Map<String, String> valores = new HashMap<>();

    //arquivo guarda o caminho completo, por exemplo
    public Configuracao() {
        arquivo = PastaDados.obter().resolve("config.txt");
    }

    public Path getArquivo() {
        return arquivo;
    }

    public void carregar() throws IOException {
        valores.clear();

        // nao existe?
        if (!Files.exists(arquivo)) {
            criarPadrao();
            return;
        }

        //Abrir o arquivo
        try (BufferedReader leitor = Files.newBufferedReader(arquivo, StandardCharsets.UTF_8)) {
            String linha;
            boolean primeiraLinha = true;
            while ((linha = leitor.readLine()) != null) {
                if (primeiraLinha && linha.startsWith("\uFEFF")) {
                    linha = linha.substring(1);
                }
                primeiraLinha = false;

                String limpa = linha.trim();
                if (limpa.isEmpty() || limpa.startsWith("#")) {
                    continue;
                }
                // Separa no primeiro "=": o valor pode conter outros
                int posicao = limpa.indexOf('=');
                if (posicao < 0) {
                    continue;
                }
                valores.put(limpa.substring(0, posicao).trim(), limpa.substring(posicao + 1).trim());
            }
        }
    }

    //a geração do arquivo inicial
    private void criarPadrao() throws IOException {
        Files.createDirectories(arquivo.getParent());
        String texto = String.join("\n",
                "# ShellTool settings (key=value format; lines starting with # are comments)",
                "",
                "# Path to adb. \"adb\" uses the system PATH.",
                "# Example: adb=C:\\platform-tools\\adb.exe",
                "adb=" + PADRAO_ADB,
                "",
                "# How AT commands reach the Android modem:",
                "#   serial = through the PC serial (COM) port the terminal exposes over USB (no root needed)",
                "#            UNISOC (A910S, A950, A960): \"SPRD LTE AT\" port; Qualcomm (A930): \"Qualcomm HS-USB Modem\"",
                "#   adb    = writes to the modem device on the terminal via adb shell (uses porta_at_android/su_android)",
                "modo_at_android=" + PADRAO_MODO_AT_ANDROID,
                "",
                "# PC serial port for AT on Android (e.g. COM12). Empty = detect automatically.",
                "# The port chosen on the main screen takes priority over this value.",
                "porta_serial_at=" + PADRAO_PORTA_SERIAL_AT,
                "",
                "# Serial port speed (8N1, RTS and DTR on)",
                "baud_serial_at=" + PADRAO_BAUD_SERIAL_AT,
                "",
                "# Only used when modo_at_android=adb:",
                "# Modem serial port on the terminal for AT commands (e.g. /dev/smd11).",
                "# Varies by manufacturer and requires root. Empty = AT via adb disabled.",
                "porta_at_android=" + PADRAO_PORTA_AT,
                "",
                "# yes = runs the AT line via su -c (needed to access the modem port)",
                "su_android=" + PADRAO_SU,
                "",
                "# Commands used by \"Record test\" on Android to read SN and PN",
                "cmd_sn_android=" + PADRAO_CMD_SN,
                "cmd_pn_android=" + PADRAO_CMD_PN,
                "",
                "# Filter Logs: keep the raw logcat captured from the terminal (masked) on this PC?",
                "#   on_failure = only when the verdict is FAIL or WARNING; always; never",
                "raw_log_keep=" + PADRAO_RAW_LOG_KEEP,
                "",
                "# Filter Logs: raw logs older than this many days are deleted when the program starts (0 = never delete)",
                "raw_log_retention_days=" + PADRAO_RAW_LOG_RETENTION_DAYS,
                "",
                "# Prepare Terminals: path to sunmiboot.exe (flashes the OS). Empty = search C:\\Ferramentas\\Sunmi",
                "sunmiboot=",
                "");
        Files.writeString(arquivo, texto.replace("\n", "\r\n"), StandardCharsets.UTF_8);
    }

    //O valor() devolve o que o usuário escreveu no config.txt para aquela chave ou,
    // se ela estiver vazia ou não existir, devolve o valor padrão, sem alterar nada.
    private String valor(String chave, String padrao) {
        String v = valores.get(chave);
        return (v == null || v.isEmpty()) ? padrao : v;
    }

    public String getAdb() {
        return valor("adb", PADRAO_ADB);
    }
    public String getPortaAtAndroid() {
        return valor("porta_at_android", PADRAO_PORTA_AT);
    }


    /*O isSuAndroid() lê a opção su_android do config.txt e devolve true se ela for “yes” ou “sim”
    (e false em qualquer outro caso), para o programa saber se deve rodar os comandos AT no Android com su -c, como root.*/
    public boolean isSuAndroid() {
        String su = valor("su_android", PADRAO_SU);
        return su.equalsIgnoreCase("yes") || su.equalsIgnoreCase("sim");
    }

    // Só "adb" volta ao caminho antigo; ausente, vazio ou outro valor = serial (config.txt antigos não têm a chave)
    public boolean isAtAndroidViaSerial() {
        return !valor("modo_at_android", PADRAO_MODO_AT_ANDROID).equalsIgnoreCase("adb");
    }

    public String getPortaSerialAt() {
        return valor("porta_serial_at", PADRAO_PORTA_SERIAL_AT);
    }

    // Valor inválido não deve impedir o uso: cai no padrão
    public int getBaudSerialAt() {
        try {
            int baud = Integer.parseInt(valor("baud_serial_at", PADRAO_BAUD_SERIAL_AT));
            return baud > 0 ? baud : Integer.parseInt(PADRAO_BAUD_SERIAL_AT);
        } catch (NumberFormatException e) {
            return Integer.parseInt(PADRAO_BAUD_SERIAL_AT);
        }
    }

    // Valor desconhecido não deve impedir o uso: cai no padrão (on_failure)
    public String getRawLogKeep() {
        String v = valor("raw_log_keep", PADRAO_RAW_LOG_KEEP).trim().toLowerCase();
        if (v.equals(RAW_LOG_ALWAYS) || v.equals(RAW_LOG_NEVER)) {
            return v;
        }
        return RAW_LOG_ON_FAILURE;
    }

    // 0 ou negativo = nunca apagar; inválido = padrão
    public int getRawLogRetentionDays() {
        try {
            return Integer.parseInt(valor("raw_log_retention_days", PADRAO_RAW_LOG_RETENTION_DAYS).trim());
        } catch (NumberFormatException e) {
            return Integer.parseInt(PADRAO_RAW_LOG_RETENTION_DAYS);
        }
    }

    public String getCmdSnAndroid() {
        return valor("cmd_sn_android", PADRAO_CMD_SN);
    }
    public String getCmdPnAndroid() {
        return valor("cmd_pn_android", PADRAO_CMD_PN);
    }

    // Prepare Terminals: caminho do sunmiboot.exe; vazio = procurar nas ferramentas da Sunmi (C:\Ferramentas\Sunmi)
    public String getSunmiboot() {
        return valor("sunmiboot", "");
    }

    public void setAdb(String caminho) throws IOException {
        gravarValor("adb", caminho);
    }

    public void setSunmiboot(String caminho) throws IOException {
        gravarValor("sunmiboot", caminho);
    }

    // Troca a linha "chave=..." do config.txt (ou acrescenta no fim), mantendo o resto do arquivo
    private void gravarValor(String chave, String valor) throws IOException {
        List<String> linhas = Files.exists(arquivo)
                ? new ArrayList<>(Files.readAllLines(arquivo, StandardCharsets.UTF_8))
                : new ArrayList<>();
        boolean trocou = false;
        for (int i = 0; i < linhas.size(); i++) {
            if (linhas.get(i).replace("\uFEFF", "").trim().startsWith(chave + "=")) {
                linhas.set(i, chave + "=" + valor);
                trocou = true;
                break;
            }
        }
        if (!trocou) {
            linhas.add(chave + "=" + valor);
        }
        Files.createDirectories(arquivo.getParent());
        Files.write(arquivo, linhas, StandardCharsets.UTF_8);
        valores.put(chave, valor);
    }
}

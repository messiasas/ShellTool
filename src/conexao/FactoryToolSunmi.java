package conexao;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/* Factory reset pelo app FactoryTool da Sunmi (P2-A11), comandado por ADB: abre o app do zero, lê a tela com
uiautomator dump e toca nos botões pelo resource-id (nunca pelo texto, que muda com o idioma).
As telas 1 e 2 têm o mesmo bt_reset, então cada tela é reconhecida por um elemento que só existe nela. */
public class FactoryToolSunmi {

    private static final String PKG = "com.sunmi.factory.tool";
    private static final String ATIVIDADE = PKG + "/.activity.MainActivity";

    private static final String MARCADOR_PRINCIPAL = PKG + ":id/bt_model_test_1";
    private static final String MARCADOR_STATUS = PKG + ":id/tv_result";
    private static final String MARCADOR_ALERTA = "android:id/message";
    private static final String BOTAO_RESET = PKG + ":id/bt_reset";
    private static final String BOTAO_OK = "android:id/button1";

    // Status da tela 2 (MMI 1, envelhecimento, MMI 2, carregamento de PUK)
    private static final String[] IDS_STATUS = {"tv_model_test_1", "tv_ageing_test", "tv_model_test_2", "tv_kmt_status"};
    // Textos aceitos como "finalizado", em português e inglês (comparados sem maiúsculas)
    private static final Set<String> STATUS_ACEITOS = Set.of("finalizado", "finished", "completed", "complete", "done");

    private static final Pattern NUMEROS = Pattern.compile("-?\\d+");

    // Erro que interrompe o reset antes do OK final (o terminal não foi apagado)
    public static class Falha extends Exception {
        public Falha(String mensagem) {
            super(mensagem);
        }
    }

    public interface Cancelamento {
        void conferir() throws InterruptedException;
    }

    private final ConexaoAdb adb;
    private final String serial;
    private final Consumer<String> log;
    private final Cancelamento cancelamento;

    public FactoryToolSunmi(ConexaoAdb adb, String serial, Consumer<String> log, Cancelamento cancelamento) {
        this.adb = adb;
        this.serial = serial;
        this.log = log;
        this.cancelamento = cancelamento;
    }

    /* Faz as 3 telas e toca em OK. Antes do OK, confere de novo que o alerta é do FactoryTool e que o
    terminal ainda é o do SN esperado. Depois do OK o reset é irreversível. */
    public void executar(String snEsperado) throws Falha, IOException, InterruptedException {
        shell("input", "keyevent", "KEYCODE_WAKEUP");

        // Tela 1: principal (-S abre do zero, para não cair numa tela antiga)
        shell("am", "start", "-S", "-n", ATIVIDADE);
        Map<String, Element> nos = esperarTela(MARCADOR_PRINCIPAL, 20);
        tocar(nos, BOTAO_RESET);
        log.accept("[RESET 1/3] Main screen: FACTORY RESET tapped.");

        // Tela 2: status
        nos = esperarTela(MARCADOR_STATUS, 20);
        Map<String, String> status = new LinkedHashMap<>();
        for (String id : IDS_STATUS) {
            Element no = nos.get(PKG + ":id/" + id);
            if (no != null) {
                status.put(id, no.getAttribute("text").trim());
            }
        }
        log.accept("[RESET] Status: " + status);
        for (Map.Entry<String, String> s : status.entrySet()) {
            if (!STATUS_ACEITOS.contains(s.getValue().toLowerCase(Locale.ROOT))) {
                throw new Falha("Test " + s.getKey() + " is \"" + s.getValue() + "\" (not finished). Reset NOT done.");
            }
        }
        tocar(nos, BOTAO_RESET);
        log.accept("[RESET 2/3] Status screen: FACTORY RESET tapped.");

        // Tela 3: alerta de confirmação
        nos = esperarTela(MARCADOR_ALERTA, 20);
        conferirAlerta(nos);
        String mensagem = nos.get(MARCADOR_ALERTA).getAttribute("text");
        log.accept("[RESET] Alert: " + (mensagem.length() > 90 ? mensagem.substring(0, 90) + "..." : mensagem));

        // Última conferência antes do passo irreversível: mesmo terminal, alerta ainda na tela
        String snAtual = shell("getprop", "ro.serialno").trim();
        if (!snAtual.equalsIgnoreCase(snEsperado)) {
            throw new Falha("Terminal SN is \"" + snAtual + "\", expected \"" + snEsperado + "\". Reset NOT done.");
        }
        shell("input", "keyevent", "KEYCODE_WAKEUP");
        nos = esperarTela(MARCADOR_ALERTA, 5);
        conferirAlerta(nos);
        cancelamento.conferir();

        tocar(nos, BOTAO_OK);
        log.accept("[RESET 3/3] OK tapped: factory reset started.");
    }

    private void conferirAlerta(Map<String, Element> nos) throws Falha {
        Element msg = nos.get(MARCADOR_ALERTA);
        if (msg == null || !PKG.equals(msg.getAttribute("package")) || !nos.containsKey(BOTAO_OK)) {
            throw new Falha("Unexpected alert on the terminal. Reset NOT done.");
        }
    }

    private Map<String, Element> esperarTela(String marcador, int timeoutSeg)
            throws Falha, IOException, InterruptedException {
        long fim = System.currentTimeMillis() + timeoutSeg * 1000L;
        do {
            cancelamento.conferir();
            Map<String, Element> nos = lerTela();
            if (nos.containsKey(marcador)) {
                return nos;
            }
            Thread.sleep(1000);
        } while (System.currentTimeMillis() < fim);
        throw new Falha("Screen with \"" + marcador + "\" did not appear within " + timeoutSeg + " s. Reset NOT done.");
    }

    // uiautomator dump + cat do XML; devolve os nós por resource-id (vazio se a leitura falhar)
    private Map<String, Element> lerTela() throws IOException {
        shell("uiautomator", "dump", "/sdcard/ui.xml");
        String xml = adb.rodar(30, "-s", serial, "exec-out", "cat", "/sdcard/ui.xml");
        Map<String, Element> nos = new HashMap<>();
        int inicio = xml.indexOf("<?xml");
        if (inicio < 0) {
            return nos;
        }
        try {
            DocumentBuilderFactory fabrica = DocumentBuilderFactory.newInstance();
            fabrica.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder construtor = fabrica.newDocumentBuilder();
            Document doc = construtor.parse(new InputSource(new StringReader(xml.substring(inicio))));
            NodeList lista = doc.getElementsByTagName("node");
            for (int i = 0; i < lista.getLength(); i++) {
                Element no = (Element) lista.item(i);
                String id = no.getAttribute("resource-id");
                if (!id.isEmpty()) {
                    nos.putIfAbsent(id, no);
                }
            }
        } catch (Exception e) {
            nos.clear();
        }
        return nos;
    }

    // Toca no centro dos bounds do nó, ex.: [80,744][640,840]
    private void tocar(Map<String, Element> nos, String id) throws Falha, IOException {
        Element no = nos.get(id);
        if (no == null) {
            throw new Falha("Button \"" + id + "\" not found on the screen. Reset NOT done.");
        }
        Matcher m = NUMEROS.matcher(no.getAttribute("bounds"));
        int[] v = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!m.find()) {
                throw new Falha("Invalid bounds for \"" + id + "\". Reset NOT done.");
            }
            v[i] = Integer.parseInt(m.group());
        }
        shell("input", "tap", String.valueOf((v[0] + v[2]) / 2), String.valueOf((v[1] + v[3]) / 2));
    }

    private String shell(String... args) throws IOException {
        String[] completo = new String[args.length + 3];
        completo[0] = "-s";
        completo[1] = serial;
        completo[2] = "shell";
        System.arraycopy(args, 0, completo, 3, args.length);
        return adb.rodar(30, completo);
    }
}

package conexao;

import avaliacao.MotorFiltroLogs;
import model.LogEvent;

import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

/* Monitor ao vivo do caderno Filter Logs (somente Prolin).
Abre uma SEGUNDA sessão Telnet (a dos outros cadernos continua livre), limpa o logcat e acompanha
"logcat -v time". A leitura, a montagem das linhas e o motor rodam em segundo plano; só os eventos
vão para a tela, via publish()/process() na EDT (Event Dispatch Thread) é a thread do Swing responsável pela tela. Nada é gravado no terminal.
Stop: Ctrl+C no logcat e fecha a sessão. */
public class MonitorLogcat extends SwingWorker<Void, LogEvent> {

    // Avisos para quem mostra a captura. Todos chamados na EDT
    public interface Ouvinte {
        void aoMudarEstado(String texto);

        void aoReceberEventos(List<LogEvent> eventos);

        // erro == null: terminou porque o usuário pediu Stop
        void aoTerminar(String erro);
    }

    // Truque das aspas (como no ColetorRetorno): o eco do comando mostra __FILTRO""_LOGS__, o echo imprime sem as aspas
    private static final String MARCADOR_INICIO = "__FILTRO_LOGS__";
    private static final String COMANDO_INICIO = "echo \"__FILTRO\"\"_LOGS__\"; logcat -v time";
    private static final String PREFIXO_SN = "__SN__:";
    private static final String PREFIXO_PN = "__PN__:";
    private static final String COMANDO_IDENTIFICACAO =
            "echo \"__S\"\"N__:$(/startup/bin/getprop ro.fac.sn)\"; echo \"__P\"\"N__:$(/startup/bin/getprop ro.fac.pn)\"";

    private static final long ESPERA_LOGIN_MS = 5_000;
    private static final long ESPERA_COMANDO_MS = 5_000;
    private static final long ESPERA_LOGCAT_MS = 10_000;
    private static final long PAUSA_ANTES_DE_FECHAR_MS = 300;
    // Fim da conexão chega pela fila como um pedaço vazio
    private static final byte[] FIM = new byte[0];

    private final String host;
    private final int porta;
    private final String login;
    private final MotorFiltroLogs motor;
    private final Ouvinte ouvinte;
    private Consumer<String> gravadorBruto;

    private final ConexaoTelnet sessao = new ConexaoTelnet();
    private final BlockingQueue<byte[]> fila = new LinkedBlockingQueue<>();
    private final LeitorLinhas leitor = new LeitorLinhas();
    // Linhas de logcat que chegaram no mesmo pedaço do marcador de início
    private final List<String> linhasDaPreparacao = new ArrayList<>();
    private boolean marcadorVisto = false;
    // As primeiras linhas depois do marcador dizem se o logcat existe no terminal
    private int linhasAposInicio = 0;
    private volatile boolean parado = false;
    private volatile boolean capturando = false;
    private volatile String sn;
    private volatile String pn;

    public MonitorLogcat(String host, int porta, String login, MotorFiltroLogs motor, Ouvinte ouvinte) {
        this.host = host;
        this.porta = porta;
        this.login = login == null ? "" : login;
        this.motor = motor;
        this.ouvinte = ouvinte;
    }

    // Recebe cada linha do logcat já mascarada (thread de fundo). Usado para gravar o log bruto no PC
    public void setGravadorBruto(Consumer<String> gravadorBruto) {
        this.gravadorBruto = gravadorBruto;
    }

    public MotorFiltroLogs getMotor() {
        return motor;
    }

    public String getSn() {
        return sn;
    }

    public String getPn() {
        return pn;
    }

    public boolean isCapturando() {
        return capturando;
    }

    // Chamado na EDT pelo botão Stop. A rede fica numa thread própria para não travar a tela
    public void parar() {
        if (parado) {
            return;
        }
        parado = true;
        Thread t = new Thread(() -> {
            try {
                if (sessao.estaConectado()) {
                    sessao.enviarCtrlC();
                    Thread.sleep(PAUSA_ANTES_DE_FECHAR_MS);
                }
            } catch (IOException | InterruptedException ignorado) {
                // fechar a sessão abaixo resolve de qualquer forma
            }
            sessao.desconectar();
        });
        t.setDaemon(true);
        t.start();
    }

    @Override
    protected Void doInBackground() throws Exception {
        estado("Opening a second Telnet session to " + host + ":" + porta + "...");
        try {
            sessao.conectarBytes(host, porta, fila::add, () -> fila.add(FIM));
        } catch (IOException ex) {
            throw new IOException(mensagemSessaoRecusada(ex.getMessage()), ex);
        }

        try {
            preparar();
        } catch (IOException ex) {
            if (parado) {
                return null;
            }
            throw ex;
        }
        if (parado) {
            return null;
        }

        capturando = true;
        estado("Capturing logcat from " + host + "...");
        for (String linha : linhasDaPreparacao) {
            tratarLinha(linha);
        }
        while (!parado) {
            byte[] pedaco = fila.take();
            if (pedaco == FIM) {
                break;
            }
            for (String linha : leitor.receber(pedaco)) {
                if (parado) {
                    break;
                }
                tratarLinha(linha);
            }
        }
        if (!parado) {
            String resto = leitor.esvaziar();
            if (resto != null) {
                tratarLinha(resto);
            }
            throw new IOException("The Telnet session used by Filter Logs was closed by the terminal.");
        }
        return null;
    }

    // Login (se pedido), SN/PN, logcat -c e início do logcat -v time
    private void preparar() throws IOException, InterruptedException {
        estado("Logging in...");
        boolean pediuLogin = esperar(t -> t.contains("login:"), ESPERA_LOGIN_MS, false);
        if (pediuLogin) {
            sessao.enviar(login);
            esperar(MonitorLogcat::pareceTerPrompt, ESPERA_LOGIN_MS, false);
        }

        estado("Reading terminal SN/PN...");
        sessao.enviar(COMANDO_IDENTIFICACAO);
        esperar(t -> pn != null, ESPERA_COMANDO_MS, false);

        estado("Clearing logcat and starting the capture...");
        sessao.enviar("logcat -c");
        sessao.enviar(COMANDO_INICIO);
        if (!esperar(t -> false, ESPERA_LOGCAT_MS, true)) {
            throw new IOException("logcat did not start on the terminal (no answer within "
                    + ESPERA_LOGCAT_MS / 1000 + " s).");
        }
    }

    /* Lê a fila até a condição sobre o texto pendente (sem fim de linha) valer, ou até o marcador do logcat
    aparecer (quando ateMarcador), ou até o tempo acabar. As linhas completas recebidas ficam guardadas. */
    private boolean esperar(Predicate<String> condicao, long tempoMs, boolean ateMarcador)
            throws IOException, InterruptedException {
        long limite = System.currentTimeMillis() + tempoMs;
        while (!parado) {
            if (condicao.test(leitor.pendente())) {
                return true;
            }
            long falta = limite - System.currentTimeMillis();
            if (falta <= 0) {
                return false;
            }
            byte[] pedaco = fila.poll(falta, TimeUnit.MILLISECONDS);
            if (pedaco == null) {
                continue;
            }
            if (pedaco == FIM) {
                throw new IOException(mensagemSessaoRecusada("the terminal closed the connection right after opening it"));
            }
            for (String linha : leitor.receber(pedaco)) {
                String limpa = linha.trim();
                if (limpa.startsWith(PREFIXO_SN)) {
                    sn = limpa.substring(PREFIXO_SN.length()).trim();
                } else if (limpa.startsWith(PREFIXO_PN)) {
                    pn = limpa.substring(PREFIXO_PN.length()).trim();
                } else if (ateMarcador && limpa.equals(MARCADOR_INICIO)) {
                    // Daqui em diante tudo é logcat: o que veio junto no mesmo pedaço também
                    marcadorVisto = true;
                    continue;
                }
                if (marcadorVisto) {
                    linhasDaPreparacao.add(linha);
                } else if (condicao.test(linha)) {
                    return true;
                }
            }
            if (marcadorVisto) {
                return true;
            }
        }
        return false;
    }

    private static boolean pareceTerPrompt(String pendente) {
        String t = pendente.trim();
        return t.endsWith("#") || t.endsWith("$") || t.endsWith(">");
    }

    private void tratarLinha(String linha) throws IOException {
        if (linha.isBlank()) {
            return;
        }
        // Se o logcat não existir no terminal, o shell responde logo depois do marcador
        if (linhasAposInicio < 5) {
            linhasAposInicio++;
            if (linha.contains("logcat: not found") || linha.contains("logcat: command not found")) {
                throw new IOException("logcat is not available on this terminal (" + linha.trim() + ").");
            }
        }
        if (gravadorBruto != null) {
            gravadorBruto.accept(motor.mascarar(linha));
        }
        List<LogEvent> eventos = motor.processar(linha);
        if (!eventos.isEmpty()) {
            publish(eventos.toArray(new LogEvent[0]));
        }
    }

    private void estado(String texto) {
        SwingUtilities.invokeLater(() -> ouvinte.aoMudarEstado(texto));
    }

    private String mensagemSessaoRecusada(String detalhe) {
        return "The terminal did not accept an additional Telnet connection (" + host + ":" + porta + ").\n"
                + "Filter Logs needs a second session, separate from the one used by the other notebooks.\n"
                + "Check that telnetd on the terminal allows more than one connection, then try again.\n\n"
                + "Details: " + detalhe;
    }

    @Override
    protected void process(List<LogEvent> eventos) {
        ouvinte.aoReceberEventos(eventos);
    }

    @Override
    protected void done() {
        sessao.desconectar();
        String erro = null;
        try {
            get();
        } catch (InterruptedException e) {
            erro = "Capture interrupted.";
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable causa = e.getCause();
            erro = causa.getMessage() == null ? causa.toString() : causa.getMessage();
        } catch (java.util.concurrent.CancellationException e) {
            erro = null;
        }
        ouvinte.aoTerminar(erro);
    }
}

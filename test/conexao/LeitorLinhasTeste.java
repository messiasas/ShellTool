package conexao;

import avaliacao.MotorFiltroLogs;
import model.LogEvent;
import persistencia.LeitorRegrasLog;
import persistencia.RegrasFilterLogs;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/* Testes da leitura de linhas por bytes e do monitor ao vivo contra um "telnetd" falso local
(nenhum terminal é necessário). Rode a classe (main). */
public class LeitorLinhasTeste {

    private static int passou = 0;
    private static int falhou = 0;

    public static void main(String[] args) throws Exception {
        leitorDeLinhas();
        monitorContraTelnetFalso();
        sessaoRecusada();

        System.out.println();
        System.out.println(passou + " passed, " + falhou + " failed");
        System.exit(falhou > 0 ? 1 : 0);
    }

    private static void leitorDeLinhas() {
        System.out.println("- LeitorLinhas");
        LeitorLinhas l = new LeitorLinhas();
        byte[] acento = "Conexão ok\n".getBytes(StandardCharsets.UTF_8);
        int corte = "Conex".length() + 1; // no meio dos 2 bytes do "ã"
        List<String> a = l.receber(java.util.Arrays.copyOfRange(acento, 0, corte));
        List<String> b = l.receber(java.util.Arrays.copyOfRange(acento, corte, acento.length));
        verificar("UTF-8 char split between reads", a.isEmpty() && b.equals(List.of("Conexão ok")));

        LeitorLinhas l2 = new LeitorLinhas();
        List<String> r = new ArrayList<>(l2.receber("um\r".getBytes()));
        r.addAll(l2.receber("\ndois\rtres\nquatro\r\n".getBytes()));
        verificar("\\r, \\n and \\r\\n split across reads", r.equals(List.of("um", "dois", "tres", "quatro")));

        LeitorLinhas l3 = new LeitorLinhas();
        List<String> lat = l3.receber(new byte[]{'n', (byte) 0xE3, 'o', '\n'});
        verificar("invalid UTF-8 falls back to Latin-1", lat.equals(List.of("não")));

        LeitorLinhas l4 = new LeitorLinhas();
        l4.receber("login: ".getBytes());
        verificar("pending text without end of line", l4.pendente().equals("login: "));
        verificar("esvaziar() returns the rest", "login: ".equals(l4.esvaziar()) && l4.esvaziar() == null);

        LeitorLinhas l5 = new LeitorLinhas();
        verificar("\\r\\0 from Telnet", l5.receber(new byte[]{'a', '\r', 0, 'b', '\n'}).equals(List.of("a", "b")));
    }

    // Servidor falso: pede login, responde SN/PN, imprime o marcador e linhas de logcat; Ctrl+C encerra
    private static void monitorContraTelnetFalso() throws Exception {
        System.out.println("- MonitorLogcat against a fake telnetd");
        List<String> recebidosPeloServidor = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch ctrlC = new CountDownLatch(1);
        ServerSocket servidor = new ServerSocket(0);
        Thread t = new Thread(() -> {
            try (Socket s = servidor.accept()) {
                OutputStream out = s.getOutputStream();
                InputStream in = s.getInputStream();
                // negociação Telnet (IAC DO ECHO) que precisa sumir
                out.write(new byte[]{(byte) 255, (byte) 253, 1});
                out.write("\r\nlogin: ".getBytes());
                out.flush();
                StringBuilder linha = new StringBuilder();
                int c;
                while ((c = in.read()) != -1) {
                    if (c == 3) {
                        recebidosPeloServidor.add("^C");
                        ctrlC.countDown();
                        out.write("^C\r\n/ # ".getBytes());
                        out.flush();
                        continue;
                    }
                    if (c == '\r') {
                        continue;
                    }
                    if (c != '\n') {
                        linha.append((char) c);
                        continue;
                    }
                    String cmd = linha.toString();
                    linha.setLength(0);
                    recebidosPeloServidor.add(cmd);
                    out.write((cmd + "\r\n").getBytes()); // eco
                    if (cmd.contains("getprop")) {
                        out.write("__SN__:1234567890\r\n__PN__:S920-0AW\r\n".getBytes());
                    } else if (cmd.contains("logcat -v time")) {
                        out.write("__FILTRO_LOGS__\r\n11-30 10:00:00.000 I/app(  1): start\r\n".getBytes());
                        out.flush();
                        byte[] l = "11-30 10:00:01.000 E/app(  1): Erro de conexao (1 de 3) não\r\n"
                                .getBytes(StandardCharsets.UTF_8);
                        int meio = l.length - 5; // corta o "ã"
                        out.write(l, 0, meio);
                        out.flush();
                        Thread.sleep(50);
                        out.write(l, meio, l.length - meio);
                        out.write("11-30 10:00:02.000 F/app(  1): SIGSEGV ICCID 89550311000123456789\r\n".getBytes());
                    }
                    out.write("/ # ".getBytes());
                    out.flush();
                }
            } catch (Exception ignorado) {
                // o cliente fechou
            }
        });
        t.setDaemon(true);
        t.start();

        MotorFiltroLogs motor = new MotorFiltroLogs(LeitorRegrasLog.ler(RegrasFilterLogs.textoPadrao()), true);
        List<LogEvent> eventos = Collections.synchronizedList(new ArrayList<>());
        List<String> brutas = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch doisEventos = new CountDownLatch(2);
        CountDownLatch terminou = new CountDownLatch(1);
        String[] erro = {"not finished"};
        MonitorLogcat m = new MonitorLogcat("127.0.0.1", servidor.getLocalPort(), "root", motor,
                new MonitorLogcat.Ouvinte() {
                    public void aoMudarEstado(String texto) {
                    }

                    public void aoReceberEventos(List<LogEvent> ev) {
                        verificar("events delivered on the EDT", javax.swing.SwingUtilities.isEventDispatchThread());
                        for (LogEvent e : ev) {
                            eventos.add(e);
                            doisEventos.countDown();
                        }
                    }

                    public void aoTerminar(String e) {
                        erro[0] = e;
                        terminou.countDown();
                    }
                });
        m.setGravadorBruto(brutas::add);
        m.execute();

        verificar("two events received", doisEventos.await(10, TimeUnit.SECONDS));
        javax.swing.SwingUtilities.invokeAndWait(m::parar);
        verificar("finished after Stop", terminou.await(5, TimeUnit.SECONDS));
        verificar("no error on Stop", erro[0] == null);
        verificar("Ctrl+C sent", ctrlC.await(2, TimeUnit.SECONDS));
        verificar("login sent", recebidosPeloServidor.contains("root"));
        verificar("logcat -c sent before logcat -v time",
                recebidosPeloServidor.indexOf("logcat -c") >= 0
                        && recebidosPeloServidor.indexOf("logcat -c") < indice(recebidosPeloServidor, "logcat -v time"));
        verificar("SN/PN read", "1234567890".equals(m.getSn()) && "S920-0AW".equals(m.getPn()));
        verificar("IP-002 event with split UTF-8 char", eventos.size() >= 1 && eventos.get(0).getIdRegra().equals("IP-002")
                && eventos.get(0).getLinha().endsWith("não"));
        verificar("SYS-001 event masked", eventos.size() >= 2 && eventos.get(1).getLinha().contains("<MASKED>"));
        verificar("raw lines: only logcat, masked", brutas.size() == 3 && brutas.get(0).endsWith("start")
                && brutas.get(2).contains("<MASKED>"));
        servidor.close();
    }

    private static void sessaoRecusada() throws Exception {
        System.out.println("- second session refused");
        ServerSocket s = new ServerSocket(0);
        int porta = s.getLocalPort();
        s.close(); // ninguém escuta nessa porta
        CountDownLatch terminou = new CountDownLatch(1);
        String[] erro = {null};
        MotorFiltroLogs motor = new MotorFiltroLogs(LeitorRegrasLog.ler(RegrasFilterLogs.textoPadrao()), true);
        new MonitorLogcat("127.0.0.1", porta, "", motor, new MonitorLogcat.Ouvinte() {
            public void aoMudarEstado(String texto) {
            }

            public void aoReceberEventos(List<LogEvent> ev) {
            }

            public void aoTerminar(String e) {
                erro[0] = e;
                terminou.countDown();
            }
        }).execute();
        verificar("finished", terminou.await(10, TimeUnit.SECONDS));
        verificar("clear English message", erro[0] != null
                && erro[0].startsWith("The terminal did not accept an additional Telnet connection"));
    }

    private static int indice(List<String> lista, String trecho) {
        synchronized (lista) {
            for (int i = 0; i < lista.size(); i++) {
                if (lista.get(i).contains(trecho)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static synchronized void verificar(String descricao, boolean condicao) {
        if (condicao) {
            passou++;
            System.out.println("    ok   " + descricao);
        } else {
            falhou++;
            System.out.println("    FAIL " + descricao);
        }
    }
}

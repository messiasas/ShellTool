package conexao;

import avaliacao.MotorFiltroLogs;
import avaliacao.ResumoFiltroLogs;
import avaliacao.TesteFiltroLogs;
import model.ConjuntoRegrasLog;
import model.LogEvent;
import persistencia.LeitorRegrasLog;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/* Ferramenta manual: acompanha o logcat de um terminal Prolin real e imprime os eventos no console.
Uso: java conexao.MonitorLogcatConsole <ip> [porta=2323] [login]   — Enter encerra (Stop) e mostra o resumo. */
public class MonitorLogcatConsole {

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.out.println("Usage: MonitorLogcatConsole <ip> [port=2323] [login]");
            return;
        }
        String host = args[0];
        int porta = args.length > 1 ? Integer.parseInt(args[1]) : 2323;
        String login = args.length > 2 ? args[2] : "";

        ConjuntoRegrasLog regras = LeitorRegrasLog.lerArquivoDoUsuario();
        for (String p : regras.problemas) {
            System.out.println("[rules] " + p);
        }
        MotorFiltroLogs motor = new MotorFiltroLogs(regras, true);
        List<LogEvent> eventos = new ArrayList<>();
        CountDownLatch fim = new CountDownLatch(1);

        MonitorLogcat monitor = new MonitorLogcat(host, porta, login, motor, new MonitorLogcat.Ouvinte() {
            public void aoMudarEstado(String texto) {
                System.out.println("[state] " + texto);
            }

            public void aoReceberEventos(List<LogEvent> ev) {
                for (LogEvent e : ev) {
                    if (!eventos.contains(e)) {
                        eventos.add(e);
                    }
                    System.out.println(e);
                }
            }

            public void aoTerminar(String erro) {
                System.out.println(erro == null ? "[stopped]" : "[error] " + erro);
                fim.countDown();
            }
        });
        monitor.execute();
        System.out.println("Press Enter to stop.");
        System.in.read();
        javax.swing.SwingUtilities.invokeAndWait(monitor::parar);
        fim.await();
        System.out.println();
        System.out.println(ResumoFiltroLogs.calcular(TesteFiltroLogs.MONITORAMENTO_GERAL, eventos, motor).texto());
        System.exit(0);
    }
}

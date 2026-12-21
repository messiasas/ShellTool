package conexao;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/* Descobre os SNs dos terminais ligados ao PC, para o Prepare Terminals, sem depender do SunmiAuthTool:
   - USB: o Windows guarda o número de série USB no ID do dispositivo, ex.: USB\VID_0E8D&PID_2006\PB1S25BM73935.
     Funciona antes do debug (só com a porta MediaTek VCOM). Lido com "pnputil /enum-devices /connected".
   - ADB: terminais já em debug (o SN vem do ro.serialno). */
public class DetectorSns {

    // Fabricantes USB aceitos: MediaTek (chipset do P2-A11)
    private static final Set<String> VIDS = Set.of("0E8D");

    // ID do dispositivo USB "pai" (sem MI_xx), cujo último trecho é o número de série; IDs gerados pelo Windows têm "&"
    private static final Pattern ID_USB = Pattern.compile(
            "USB\\\\VID_([0-9A-F]{4})&PID_[0-9A-F]{4}\\\\([A-Z0-9]{6,})\\s*$", Pattern.CASE_INSENSITIVE);

    // Um SN e de onde ele foi visto
    public static class SnDetectado {
        public final String sn;
        public final Set<String> origens;

        public SnDetectado(String sn, Set<String> origens) {
            this.sn = sn;
            this.origens = origens;
        }

        @Override
        public String toString() {
            return sn + "  (" + String.join(", ", origens) + ")";
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof SnDetectado && ((SnDetectado) o).sn.equalsIgnoreCase(sn);
        }

        @Override
        public int hashCode() {
            return sn.toUpperCase(Locale.ROOT).hashCode();
        }
    }

    // Serial do adb -> ro.serialno, para não perguntar de novo a cada atualização
    private final Map<String, String> snPorSerial = new LinkedHashMap<>();

    public synchronized List<SnDetectado> detectar(String caminhoAdb) {
        Map<String, Set<String>> encontrados = new LinkedHashMap<>();

        for (String sn : snsUsb()) {
            encontrados.computeIfAbsent(sn, k -> new LinkedHashSet<>()).add("USB");
        }

        try {
            ConexaoAdb adb = new ConexaoAdb(caminhoAdb);
            for (String serial : adb.listarDispositivos().prontos) {
                String sn = snPorSerial.get(serial);
                if (sn == null) {
                    sn = adb.rodar(10, "-s", serial, "shell", "getprop", "ro.serialno").trim();
                    if (sn.isEmpty() || sn.contains(" ")) {
                        sn = serial;
                    }
                    snPorSerial.put(serial, sn);
                }
                encontrados.computeIfAbsent(sn.toUpperCase(Locale.ROOT), k -> new LinkedHashSet<>()).add("ADB");
            }
        } catch (IOException e) {
            // adb ausente: segue só com o USB
        }

        List<SnDetectado> lista = new ArrayList<>();
        encontrados.forEach((sn, origens) -> lista.add(new SnDetectado(sn, origens)));
        return lista;
    }

    // SNs USB dos dispositivos conectados agora (pnputil existe a partir do Windows 10 2004)
    static List<String> snsUsb() {
        List<String> sns = new ArrayList<>();
        try {
            Process p = new ProcessBuilder("pnputil", "/enum-devices", "/connected", "/class", "USB")
                    .redirectErrorStream(true).start();
            p.getOutputStream().close();
            byte[][] saida = new byte[1][];
            Thread leitor = new Thread(() -> {
                try {
                    saida[0] = p.getInputStream().readAllBytes();
                } catch (IOException e) {
                    saida[0] = new byte[0];
                }
            });
            leitor.setDaemon(true);
            leitor.start();
            if (!p.waitFor(15, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return sns;
            }
            leitor.join(2000);
            if (saida[0] == null) {
                return sns;
            }
            // Os rótulos vêm no idioma do Windows; só os IDs interessam, e eles são ASCII
            String texto = new String(saida[0], Charset.defaultCharset());
            for (String linha : texto.split("\\r?\\n")) {
                Matcher m = ID_USB.matcher(linha);
                if (m.find() && VIDS.contains(m.group(1).toUpperCase(Locale.ROOT))) {
                    String sn = m.group(2).toUpperCase(Locale.ROOT);
                    if (!sns.contains(sn)) {
                        sns.add(sn);
                    }
                }
            }
        } catch (IOException e) {
            // pnputil ausente: segue só com o ADB
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return sns;
    }
}

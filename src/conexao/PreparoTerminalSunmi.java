package conexao;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/* Fluxo do Prepare Terminals para o Sunmi P2-A11, rodado fora da EDT:
   1. ADB: espera o terminal com o SN escolhido no adb e com o boot completo. Se demorar, o operador
      reconecta o cabo e usa o Refresh.
   2. ROM download: autoriza EN_ROM_DL no SunmiAuthTool (libera o modo sunmiboot; não reinicia o terminal).
      Se der erro, segue mesmo assim para a instalação do SO.
   3. OS: reinicia o terminal em modo sunmiboot, grava as partições do sunmiboot_scatter.txt e espera o
      terminal voltar no ADB com o SO novo.
   4. Factory reset: FactoryTool do início ao fim.
   5. Debug (só pacote Debug): espera o terminal voltar no USB depois do reset, autoriza APP_DEBUG e clica
      em Sim; o terminal reinicia. Concluída quando o SN sai do USB.
   6. Aplicação (se o pacote tiver .apk): espera o terminal voltar no ADB em debug e roda "adb install".
   Antes de cada Do Auth o ShellTool confere que o SN é o único terminal no USB e que a porta MediaTek VCOM
   (por onde o SunmiAuthTool fala com o terminal) existe. */
public class PreparoTerminalSunmi {

    public enum Etapa { ADB, ROM_DL, OS, RESET, DEBUG, APP }

    public enum Estado { PENDENTE, ANDAMENTO, CONCLUIDA, AVISO, FALHA }

    // Avisos para a tela; chamados da thread do fluxo
    public interface Ouvinte {
        void log(String texto);

        void etapa(Etapa etapa, Estado estado, String detalhe);

        // Liga/desliga o botão Refresh e o aviso de reconectar o cabo
        void aguardandoRefresh(boolean aguardando);

        // Pode o usuário cancelar agora? (não durante o Do Auth)
        void cancelavel(boolean cancelavel);

        // Caixa de diálogo pedindo para o usuário abrir (e logar) o SunmiAuthTool; false = cancelou
        boolean pedirAbrirAuthTool(String mensagem);
    }

    private static final int ESPERA_ADB_SEG = 120;
    private static final int ESPERA_BOOT_SEG = 120;
    private static final int ESPERA_DESLIGAR_SEG = 60;
    private static final int ESPERA_SUNMIBOOT_SEG = 180;
    // Primeiro boot depois da gravação do SO
    private static final int ESPERA_PRIMEIRO_BOOT_SEG = 3 * 60;
    // Debug no fim: o terminal está terminando o reset/iniciando; o SunmiAuthTool pode ainda não achá-lo
    private static final int TENTATIVAS_DEBUG = 20;
    private static final int INTERVALO_TENTATIVA_SEG = 15;
    private static final int ESPERA_VOLTAR_USB_SEG = 15 * 60;
    // Por partição; o super.img passa de 1,5 GB
    private static final int TIMEOUT_FLASH_SEG = 30 * 60;
    // Reinício depois do APP_DEBUG, até o terminal reaparecer no USB
    private static final int ESPERA_REINICIO_DEBUG_SEG = 3 * 60;
    private static final int TIMEOUT_INSTALAR_SEG = 5 * 60;
    private static final int TENTATIVAS_INSTALAR = 3;

    private final ConexaoAdb adb;
    private final String caminhoSunmiboot;
    private final String sn;
    private final Path arquivoScatter;
    private final boolean modoDebug;
    private final Path arquivoApp;
    private final Ouvinte ouvinte;
    private final SunmiAuthTool authTool = new SunmiAuthTool();

    private volatile boolean cancelado;
    private volatile boolean refreshPedido;

    /* caminhoSunmiboot: null se o sunmiboot.exe não foi encontrado (a execução para antes de começar).
    modoDebug: modo do pacote; só o pacote Debug faz a etapa 5 (o terminal termina em debug).
    arquivoApp: .apk instalado no fim; null se o pacote não tem aplicação. */
    public PreparoTerminalSunmi(String adb, String caminhoSunmiboot, String sn, Path arquivoScatter,
                                boolean modoDebug, Path arquivoApp, Ouvinte ouvinte) {
        this.adb = new ConexaoAdb(adb);
        this.caminhoSunmiboot = caminhoSunmiboot;
        this.sn = sn.trim();
        this.arquivoScatter = arquivoScatter;
        this.modoDebug = modoDebug;
        this.arquivoApp = arquivoApp;
        this.ouvinte = ouvinte;
    }

    public void cancelar() {
        cancelado = true;
    }

    public void pedirRefresh() {
        refreshPedido = true;
    }

    // Fluxo completo; devolve true se todas as etapas terminaram
    public boolean executar() {
        return executar(Etapa.ADB);
    }

    /* Roda a partir da etapa "inicio" até o fim (botão de play de cada etapa: refazer o que falhou sem repetir tudo).
    Devolve true se todas as etapas a partir dela terminaram. */
    public boolean executar(Etapa inicio) {
        Etapa atual = inicio;
        try {
            // O SO é conferido antes de tudo, para não gastar crédito com um pacote que não vai gravar
            ScatterSunmiboot scatter = inicio.ordinal() <= Etapa.OS.ordinal() ? conferirSo() : null;
            if (arquivoApp != null && !Files.isRegularFile(arquivoApp)) {
                throw new FalhaEtapa("Application file not found: " + arquivoApp + ". Nothing was done.");
            }
            String serial = null;
            boolean emSunmiboot = inicio.ordinal() <= Etapa.OS.ordinal()
                    && contemSn(new Sunmiboot(caminhoSunmiboot).dispositivos());
            if (emSunmiboot) {
                // Já em modo sunmiboot (ex.: gravação anterior interrompida): vai direto para a gravação
                ouvinte.log("[OS] Terminal " + sn + " is already in sunmiboot mode: going straight to the OS flash.");
                for (Etapa e : new Etapa[]{Etapa.ADB, Etapa.ROM_DL}) {
                    if (e.ordinal() >= inicio.ordinal()) {
                        ouvinte.etapa(e, Estado.CONCLUIDA, "Skipped - terminal in sunmiboot mode");
                    }
                }
            } else {
                // 1. Terminal no ADB. Começando mais adiante (OS ou reset), o terminal também precisa estar no ADB.
                if (inicio.ordinal() <= Etapa.OS.ordinal() || inicio == Etapa.RESET) {
                    atual = inicio == Etapa.ADB ? Etapa.ADB : inicio;
                    serial = acharNoAdb(atual);
                    if (inicio == Etapa.ADB) {
                        ouvinte.etapa(Etapa.ADB, Estado.CONCLUIDA, "Terminal recognized (" + serial + ")");
                    }
                }

                // 2. ROM download: se der erro, segue para a instalação do SO mesmo assim
                if (inicio.ordinal() <= Etapa.ROM_DL.ordinal()) {
                    atual = Etapa.ROM_DL;
                    try {
                        etapaRomDl();
                    } catch (FalhaEtapa | IOException e) {
                        ouvinte.log("[ROM] WARNING: " + e.getMessage() + " Continuing to the OS installation.");
                        ouvinte.etapa(Etapa.ROM_DL, Estado.AVISO, "Not authorized - continuing to the OS installation");
                    }
                }
            }
            // 3. SO
            if (inicio.ordinal() <= Etapa.OS.ordinal()) {
                atual = Etapa.OS;
                serial = etapaSo(serial, scatter);
            }
            // 4. Factory reset
            if (inicio.ordinal() <= Etapa.RESET.ordinal()) {
                atual = Etapa.RESET;
                etapaReset(serial);
            }
            // 5. Debug (só pacote Debug)
            if (inicio.ordinal() <= Etapa.DEBUG.ordinal()) {
                atual = Etapa.DEBUG;
                etapaDebugFinal();
            }
            // 6. Aplicação
            atual = Etapa.APP;
            etapaApp(inicio);
            return true;
        } catch (InterruptedException e) {
            ouvinte.etapa(atual, Estado.FALHA, "Cancelled");
            ouvinte.log("Cancelled by the user.");
        } catch (FactoryToolSunmi.Falha | FalhaEtapa e) {
            ouvinte.etapa(atual, Estado.FALHA, e.getMessage());
            ouvinte.log("ERROR: " + e.getMessage());
        } catch (IOException e) {
            ouvinte.etapa(atual, Estado.FALHA, e.getMessage());
            ouvinte.log("ERROR: " + e.getMessage());
        } finally {
            ouvinte.aguardandoRefresh(false);
        }
        return false;
    }

    private static class FalhaEtapa extends Exception {
        FalhaEtapa(String mensagem) {
            super(mensagem);
        }
    }

    // ------------------------------------ 2. ROM download ------------------------------------

    // EN_ROM_DL: libera o modo sunmiboot (gravação do SO). Não reinicia o terminal.
    private void etapaRomDl() throws IOException, InterruptedException, FalhaEtapa {
        ouvinte.etapa(Etapa.ROM_DL, Estado.ANDAMENTO, "Checking SunmiAuthTool...");
        garantirAuthToolLogada(Etapa.ROM_DL);
        conferirUnicoNoUsb("[ROM]");
        if (!portaVcomPresente()) {
            throw new FalhaEtapa("The MediaTek USB VCOM port is not present (terminal USB mode is probably "
                    + "\"File transfer\"), so SunmiAuthTool cannot reach it. EN_ROM_DL was not authorized.");
        }
        conferirCancelamento();

        SunmiAuthTool.Resposta r = autorizar(Etapa.ROM_DL, SunmiAuthTool.Tipo.EN_ROM_DL, "[ROM]");
        if (!r.ok() && r.sim("SEM_DISPOSITIVO")) {
            throw new FalhaEtapa("SunmiAuthTool did not find the terminal (\"" + r.valor("LOG") + "\"). No credit was used. "
                    + "Wait for the terminal to finish booting, check the USB cable and click Start again.");
        }
        if (!r.ok()) {
            throw new FalhaEtapa(r.erro);
        }
        ouvinte.log("[ROM] EN_ROM_DL credits: " + r.valor("CREDITOS_ANTES") + " -> " + r.valor("CREDITOS"));
        ouvinte.etapa(Etapa.ROM_DL, Estado.CONCLUIDA, "ROM download enabled (EN_ROM_DL)");
    }

    // O SunmiAuthTool autoriza o terminal que estiver no USB: só segue se for exatamente o SN escolhido
    private void conferirUnicoNoUsb(String prefixo) throws FalhaEtapa {
        List<String> usb = DetectorSns.snsUsb();
        ouvinte.log(prefixo + " Terminals on USB: " + (usb.isEmpty() ? "none" : usb));
        if (!contemSn(usb)) {
            throw new FalhaEtapa("Terminal " + sn + " is not connected by USB. Nothing was authorized.");
        }
        if (usb.size() > 1) {
            throw new FalhaEtapa("More than one terminal on USB " + usb + ". Leave only " + sn
                    + " connected. Nothing was authorized.");
        }
    }

    /* Do Auth de um tipo; o cancelamento fica desligado enquanto isso (o crédito é gasto no Do Auth).
    O SunmiAuthTool fala com o terminal pelo próprio servidor ADB (sunmitool, porta 5036). Dois servidores ADB não
    usam o mesmo terminal ao mesmo tempo: o do ShellTool é parado antes, e o do SunmiAuthTool solta o terminal depois. */
    private SunmiAuthTool.Resposta autorizar(Etapa etapa, SunmiAuthTool.Tipo tipo, String prefixo)
            throws IOException, InterruptedException {
        ouvinte.cancelavel(false);
        ouvinte.etapa(etapa, Estado.ANDAMENTO, "Authorizing " + tipo + "...");
        SunmiAuthTool.Resposta r;
        try {
            adb.rodar(15, "kill-server");
            r = authTool.autorizar(tipo);
        } finally {
            devolverTerminalAoShellTool(prefixo);
            ouvinte.cancelavel(true);
        }
        for (String linha : r.linhas) {
            ouvinte.log(prefixo + " " + linha);
        }
        return r;
    }

    // Porta do servidor ADB que o SunmiAuthTool sobe (sunmitool.exe)
    private static final int PORTA_ADB_AUTHTOOL = 5036;

    // Pede ao servidor ADB do SunmiAuthTool para soltar o terminal (kill-server pelo próprio sunmitool) e sobe o do ShellTool
    private void devolverTerminalAoShellTool(String prefixo) throws IOException, InterruptedException {
        List<String> sunmitools = ProcessHandle.allProcesses()
                .map(p -> p.info().command().orElse(""))
                .filter(c -> c.toLowerCase(java.util.Locale.ROOT).endsWith("\\sunmitool.exe"))
                .distinct()
                .collect(java.util.stream.Collectors.toList());
        for (String exe : sunmitools) {
            try {
                Process p = new ProcessBuilder(exe, "-P", String.valueOf(PORTA_ADB_AUTHTOOL), "kill-server")
                        .redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
                ouvinte.log(prefixo + " SunmiAuthTool's ADB server released the terminal.");
            } catch (IOException e) {
                ouvinte.log(prefixo + " Could not stop SunmiAuthTool's ADB server: " + e.getMessage());
            }
        }
        adb.rodar(15, "start-server");
        Thread.sleep(2000);
    }

    // Porta "MediaTek USB VCOM": o SunmiAuthTool fala com o terminal por ela (some no modo USB "transferência de arquivos")
    private boolean portaVcomPresente() {
        try {
            for (ConexaoSerial.Porta p : ConexaoSerial.listarPortas()) {
                String texto = (p.descricao + " " + p.descricaoUsb).toLowerCase(java.util.Locale.ROOT);
                if (texto.contains("mediatek") || texto.contains("vcom")) {
                    return true;
                }
            }
        } catch (IOException e) {
            // Sem a biblioteca serial não dá para conferir: deixa o SunmiAuthTool tentar
            return true;
        }
        return false;
    }

    // ------------------------------------ 5. debug ------------------------------------

    /* Debug no fim (só pacote Debug): depois do factory reset o terminal reinicia e fica em release (sem ADB).
    Espera ele voltar no USB com a porta VCOM e autoriza APP_DEBUG. Enquanto ele termina de iniciar, o
    SunmiAuthTool pode não achá-lo ("Not Find Device" / "GetAuthCode Error", sem gastar crédito): tenta de novo. */
    private void etapaDebugFinal() throws IOException, InterruptedException, FalhaEtapa {
        if (!modoDebug) {
            ouvinte.log("[DEBUG] Release package: the terminal stays in release mode.");
            ouvinte.etapa(Etapa.DEBUG, Estado.CONCLUIDA, "Not needed (Release package)");
            return;
        }
        garantirAuthToolLogada(Etapa.DEBUG);

        SunmiAuthTool.Resposta r = null;
        for (int tentativa = 1; tentativa <= TENTATIVAS_DEBUG; tentativa++) {
            esperarTerminalNoUsbComVcom();

            // Ainda no ADB depois do reset: o debug continua ativo, não gasta crédito
            if (procurarNoAdb() != null) {
                ouvinte.log("[DEBUG] Terminal " + sn + " is on ADB: debug is already active.");
                ouvinte.etapa(Etapa.DEBUG, Estado.CONCLUIDA, "Already in debug mode");
                return;
            }
            conferirUnicoNoUsb("[DEBUG]");
            conferirCancelamento();

            r = autorizar(Etapa.DEBUG, SunmiAuthTool.Tipo.APP_DEBUG, "[AUTH]");
            if (r.ok()) {
                break;
            }
            if (!r.sim("SEM_DISPOSITIVO")) {
                throw new FalhaEtapa(r.erro);
            }
            ouvinte.log("[DEBUG] SunmiAuthTool could not reach the terminal yet (\"" + r.valor("LOG")
                    + "\", no credit used). Trying again in " + INTERVALO_TENTATIVA_SEG + " s ("
                    + tentativa + "/" + TENTATIVAS_DEBUG + ")...");
            ouvinte.etapa(Etapa.DEBUG, Estado.ANDAMENTO, "Terminal not ready - trying again ("
                    + tentativa + "/" + TENTATIVAS_DEBUG + ")");
            dormir(INTERVALO_TENTATIVA_SEG * 1000L);
        }
        if (r == null || !r.ok()) {
            throw new FalhaEtapa("SunmiAuthTool could not reach the terminal after " + TENTATIVAS_DEBUG
                    + " attempts. No credit was used. Check the USB cable and the terminal screen.");
        }
        ouvinte.log("[AUTH] APP_DEBUG credits: " + r.valor("CREDITOS_ANTES") + " -> " + r.valor("CREDITOS"));

        String snFerramenta = r.valor("SN");
        if (!snFerramenta.isEmpty() && !snFerramenta.equalsIgnoreCase(sn)) {
            ouvinte.log("[AUTH] WARNING: SunmiAuthTool shows SN " + snFerramenta + ", but the SN entered is " + sn + ".");
        }

        // Concluída quando o terminal desliga: o dispositivo USB com esse SN some
        ouvinte.etapa(Etapa.DEBUG, Estado.ANDAMENTO, "Authorized - waiting for the terminal to reboot...");
        long fim = System.currentTimeMillis() + ESPERA_DESLIGAR_SEG * 1000L;
        while (System.currentTimeMillis() < fim) {
            if (!contemSn(DetectorSns.snsUsb())) {
                ouvinte.log("[DEBUG] Terminal turned off (left the USB). Rebooting.");
                ouvinte.etapa(Etapa.DEBUG, Estado.CONCLUIDA, "Debug authorized - terminal rebooted");
                return;
            }
            dormir(1000);
        }
        ouvinte.log("[DEBUG] Shutdown was not detected within " + ESPERA_DESLIGAR_SEG + " s; continuing.");
        ouvinte.etapa(Etapa.DEBUG, Estado.AVISO, "Authorized - shutdown not detected");
    }

    // ------------------------------------ 6. aplicação ------------------------------------

    /* Instala o .apk do pacote pelo ADB. O pacote Release termina sem ADB depois do reset, então não dá para
    instalar; só tenta se o usuário começou por esta etapa. */
    private void etapaApp(Etapa inicio) throws IOException, InterruptedException, FalhaEtapa {
        if (arquivoApp == null) {
            ouvinte.log("[APP] No application in the package.");
            ouvinte.etapa(Etapa.APP, Estado.CONCLUIDA, "Not needed (no application in the package)");
            return;
        }
        String nome = arquivoApp.getFileName().toString();
        if (!modoDebug && inicio != Etapa.APP) {
            ouvinte.log("[APP] WARNING: Release package: the terminal has no ADB after the reset. "
                    + nome + " was NOT installed.");
            ouvinte.etapa(Etapa.APP, Estado.AVISO, "Not installed - Release package has no ADB");
            return;
        }

        String saida = "";
        for (int tentativa = 1; tentativa <= TENTATIVAS_INSTALAR; tentativa++) {
            esperarReinicioDebug();
            String serial = acharNoAdb(Etapa.APP);

            ouvinte.log("[APP] Installing " + nome + "...");
            ouvinte.etapa(Etapa.APP, Estado.ANDAMENTO, "Installing " + nome + "...");
            // -r: troca a versão já instalada; -t: aceita .apk de teste (testOnly)
            ouvinte.cancelavel(false);
            try {
                saida = adb.rodar(TIMEOUT_INSTALAR_SEG, "-s", serial, "install", "-r", "-t",
                        arquivoApp.toAbsolutePath().toString());
            } finally {
                ouvinte.cancelavel(true);
            }
            for (String linha : saida.split("\n")) {
                if (!linha.isBlank()) {
                    ouvinte.log("[APP]   " + linha.trim());
                }
            }
            if (saida.lines().anyMatch(l -> l.trim().equals("Success"))) {
                ouvinte.log("[APP] " + nome + " installed.");
                ouvinte.etapa(Etapa.APP, Estado.CONCLUIDA, "Installed: " + nome);
                return;
            }
            // Recusa do Android (INSTALL_FAILED_..., INSTALL_PARSE_FAILED_...) ou timeout: repetir não resolve
            if (saida.isBlank() || saida.contains("INSTALL_")) {
                break;
            }
            // Terminal caiu do ADB ou ainda subindo os serviços
            if (tentativa < TENTATIVAS_INSTALAR) {
                ouvinte.log("[APP] Trying again (" + (tentativa + 1) + "/" + TENTATIVAS_INSTALAR + ")...");
                dormir(10000);
            }
        }
        throw new FalhaEtapa("Could not install " + nome + ": "
                + (saida.isBlank() ? "no answer from adb (timeout)" : saida.substring(saida.lastIndexOf('\n') + 1).trim()));
    }

    /* Espera o terminal reaparecer no USB ou no ADB. Só depois disso o acharNoAdb consegue tirar o terminal do
    servidor ADB do SunmiAuthTool, se ele o pegar primeiro. */
    private void esperarReinicioDebug() throws IOException, InterruptedException {
        ouvinte.etapa(Etapa.APP, Estado.ANDAMENTO, "Waiting for the terminal to restart...");
        long fim = System.currentTimeMillis() + ESPERA_REINICIO_DEBUG_SEG * 1000L;
        while (System.currentTimeMillis() < fim) {
            if (procurarNoAdb() != null) {
                return;
            }
            if (contemSn(DetectorSns.snsUsb())) {
                dormir(10000); // tempo para o ADB subir
                return;
            }
            dormir(2000);
        }
    }

    // Espera o SN no USB com a porta MediaTek VCOM (o terminal ligou depois do reset); +10 s para ele assentar
    private void esperarTerminalNoUsbComVcom() throws InterruptedException, FalhaEtapa {
        long inicio = System.currentTimeMillis();
        boolean avisou = false;
        while (!(contemSn(DetectorSns.snsUsb()) && portaVcomPresente())) {
            if (!avisou) {
                avisou = true;
                ouvinte.log("[DEBUG] Waiting for " + sn + " to come back on USB (with the MediaTek VCOM port)...");
                ouvinte.etapa(Etapa.DEBUG, Estado.ANDAMENTO, "Waiting for the terminal after the factory reset...");
            }
            if (System.currentTimeMillis() - inicio > ESPERA_VOLTAR_USB_SEG * 1000L) {
                throw new FalhaEtapa("Terminal " + sn + " did not come back on USB with the MediaTek VCOM port within "
                        + (ESPERA_VOLTAR_USB_SEG / 60) + " min. Check the cable and the USB mode (not \"File transfer\").");
            }
            dormir(3000);
        }
        if (avisou) {
            dormir(10000);
        }
    }

    // Pede ao usuário para abrir e logar o SunmiAuthTool até a ferramenta estar pronta (ou ele cancelar)
    private void garantirAuthToolLogada(Etapa etapa) throws IOException, InterruptedException, FalhaEtapa {
        while (true) {
            conferirCancelamento();
            SunmiAuthTool.Resposta s = authTool.status();
            if (!s.ok()) {
                throw new FalhaEtapa(s.erro);
            }
            if (s.sim("LOGADA")) {
                ouvinte.log("SunmiAuthTool is logged in.");
                return;
            }
            String mensagem = s.sim("ABERTA")
                    ? "SunmiAuthTool is open but not logged in.\n\nLog in to SunmiAuthTool, then click OK."
                    : "Preparing the terminal needs SunmiAuthTool (ROM download and debug authorizations).\n\n"
                            + "Open SunmiAuthTool and log in, then click OK.";
            ouvinte.log((s.sim("ABERTA") ? "SunmiAuthTool is not logged in." : "SunmiAuthTool is not open."));
            ouvinte.etapa(etapa, Estado.ANDAMENTO, "Waiting for SunmiAuthTool");
            if (!ouvinte.pedirAbrirAuthTool(mensagem)) {
                throw new InterruptedException();
            }
        }
    }

    private boolean contemSn(List<String> sns) {
        for (String s : sns) {
            if (s.equalsIgnoreCase(sn)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------ 1. ADB ------------------------------------

    // Terminal no ADB do ShellTool com o boot completo (o servidor ADB do SunmiAuthTool pode estar com ele: pede para soltar)
    private String acharNoAdb(Etapa etapa) throws IOException, InterruptedException, FalhaEtapa {
        if (procurarNoAdb() == null && contemSn(DetectorSns.snsUsb())) {
            devolverTerminalAoShellTool("[ADB]");
        }
        return esperarAdbEBoot(etapa);
    }

    /* Espera o terminal com o SN voltar no adb e terminar o boot; os avisos vão para a linha "etapa" da tela.
    Devolve o serial do adb. */
    private String esperarAdbEBoot(Etapa etapa) throws IOException, InterruptedException, FalhaEtapa {
        ouvinte.etapa(etapa, Estado.ANDAMENTO, "Waiting for " + sn + " on ADB...");
        refreshPedido = false;
        long inicio = System.currentTimeMillis();
        boolean reiniciouServidor = false;
        boolean pediuCabo = false;
        String serial;
        while ((serial = procurarNoAdb()) == null) {
            long decorrido = (System.currentTimeMillis() - inicio) / 1000;
            if (refreshPedido) {
                refreshPedido = false;
                ouvinte.log("[ADB] Refresh: restarting the adb server...");
                adb.rodar(15, "kill-server");
                adb.rodar(30, "start-server");
                continue;
            }
            if (decorrido >= ESPERA_ADB_SEG && !reiniciouServidor) {
                reiniciouServidor = true;
                ouvinte.log("[ADB] Not found after " + ESPERA_ADB_SEG + " s: restarting the adb server...");
                adb.rodar(15, "kill-server");
                adb.rodar(30, "start-server");
                continue;
            }
            if (reiniciouServidor && !pediuCabo) {
                pediuCabo = true;
                ouvinte.log(">>> Terminal not found. Unplug and plug the USB cable back in, then click Refresh.");
                ouvinte.etapa(etapa, Estado.AVISO, "Not found - reconnect the USB cable and click Refresh");
                ouvinte.aguardandoRefresh(true);
            }
            dormir(pediuCabo ? 3000 : 2000);
        }
        ouvinte.aguardandoRefresh(false);
        ouvinte.log("[ADB] Terminal " + sn + " is on ADB (" + serial + "). Waiting for the boot...");
        ouvinte.etapa(etapa, Estado.ANDAMENTO, "Found - waiting for the boot to finish...");

        long fim = System.currentTimeMillis() + ESPERA_BOOT_SEG * 1000L;
        while (!"1".equals(adb.rodar(10, "-s", serial, "shell", "getprop", "sys.boot_completed"))) {
            if (System.currentTimeMillis() > fim) {
                throw new FalhaEtapa("Boot did not finish within " + ESPERA_BOOT_SEG + " s.");
            }
            dormir(2000);
        }
        dormir(5000); // folga para o launcher e os serviços subirem
        ouvinte.log("[ADB] Boot complete.");
        return serial;
    }

    // Serial do adb do terminal com o SN informado (pelo nome no adb ou pelo ro.serialno); null se não estiver
    private String procurarNoAdb() throws IOException {
        ConexaoAdb.Dispositivos d = adb.listarDispositivos();
        for (String s : d.prontos) {
            if (s.equalsIgnoreCase(sn)) {
                return s;
            }
        }
        for (String s : d.prontos) {
            if (adb.rodar(10, "-s", s, "shell", "getprop", "ro.serialno").equalsIgnoreCase(sn)) {
                return s;
            }
        }
        return null;
    }

    // ------------------------------------ 3. SO ------------------------------------

    // Scatter válido (comandos conhecidos, imagens na pasta) e sunmiboot.exe presente
    private ScatterSunmiboot conferirSo() throws FalhaEtapa {
        if (arquivoScatter == null || !arquivoScatter.getFileName().toString().equalsIgnoreCase(ScatterSunmiboot.NOME_ARQUIVO)) {
            throw new FalhaEtapa("The package OS must be a " + ScatterSunmiboot.NOME_ARQUIVO
                    + " file. Recreate the package in the Package tab.");
        }
        ScatterSunmiboot scatter;
        try {
            scatter = ScatterSunmiboot.ler(arquivoScatter);
        } catch (IOException e) {
            throw new FalhaEtapa("Invalid OS: " + e.getMessage());
        }
        if (caminhoSunmiboot == null) {
            throw new FalhaEtapa("sunmiboot.exe not found. Set its path in config.txt (sunmiboot=...).");
        }
        ouvinte.log("[OS] " + scatter.getNomeSo() + ": " + scatter.getFlashes().size() + " partitions. sunmiboot: "
                + caminhoSunmiboot);
        return scatter;
    }

    /* Reinicia em modo sunmiboot (se serial != null; null = já está nele), grava as partições na ordem do scatter
    e espera o terminal voltar no ADB. Devolve o serial do adb depois do SO novo. */
    private String etapaSo(String serial, ScatterSunmiboot scatter) throws IOException, InterruptedException, FalhaEtapa {
        Sunmiboot sunmiboot = new Sunmiboot(caminhoSunmiboot);
        if (serial != null) {
            ouvinte.etapa(Etapa.OS, Estado.ANDAMENTO, "Rebooting into sunmiboot mode...");
            ouvinte.log("[OS] Rebooting " + sn + " into sunmiboot mode...");
            // Confere que o comando chegou ao terminal (ex.: preso em outro servidor ADB = "device not found")
            String saida = adb.rodar(30, "-s", serial, "reboot", "bootloader");
            if (saida.toLowerCase(java.util.Locale.ROOT).matches("(?s).*(error|not found|offline|unauthorized).*")) {
                throw new FalhaEtapa("\"adb reboot bootloader\" failed: " + saida.trim() + ". Nothing was written.");
            }
        }
        esperarSunmiboot(sunmiboot, serial != null);

        // A partir da primeira gravação não dá para parar no meio: o terminal ficaria sem SO
        List<ScatterSunmiboot.Comando> flashes = scatter.getFlashes();
        boolean reiniciou = false;
        int feitos = 0;
        ouvinte.cancelavel(false);
        try {
            for (ScatterSunmiboot.Comando c : scatter.getComandos()) {
                if (c.ehFlash()) {
                    feitos++;
                    ouvinte.etapa(Etapa.OS, Estado.ANDAMENTO,
                            "Flashing " + c.particao() + " (" + feitos + "/" + flashes.size() + ")...");
                    ouvinte.log("[OS] " + c);
                } else {
                    ouvinte.etapa(Etapa.OS, Estado.ANDAMENTO, "Rebooting with the new OS...");
                    ouvinte.log("[OS] sunmiboot reboot");
                    reiniciou = true;
                }
                StringBuilder saida = new StringBuilder();
                String[] args = new String[c.args.size() + 2];
                args[0] = "-s";
                args[1] = sn;
                for (int i = 0; i < c.args.size(); i++) {
                    args[i + 2] = c.args.get(i);
                }
                int rc = sunmiboot.rodar(TIMEOUT_FLASH_SEG, linha -> {
                    saida.append(linha);
                    ouvinte.log("[OS]   " + linha.trim());
                }, args);
                if (rc != 0 || saida.toString().contains("FAILED")) {
                    throw new FalhaEtapa(falhaGravacao(sunmiboot, c, feitos, rc));
                }
            }
            if (!reiniciou) {
                ouvinte.log("[OS] sunmiboot reboot");
                sunmiboot.rodar(60, linha -> ouvinte.log("[OS]   " + linha.trim()), "-s", sn, "reboot");
            }
        } finally {
            ouvinte.cancelavel(true);
        }
        ouvinte.log("[OS] " + scatter.getNomeSo() + " flashed. Waiting for the terminal to boot...");

        // O primeiro boot depois da gravação é demorado: espera fixa antes de procurar o terminal no ADB
        ouvinte.log("[OS] First boot after the flash takes a while: waiting " + (ESPERA_PRIMEIRO_BOOT_SEG / 60) + " min...");
        long fimEspera = System.currentTimeMillis() + ESPERA_PRIMEIRO_BOOT_SEG * 1000L;
        long restante;
        while ((restante = fimEspera - System.currentTimeMillis()) > 0) {
            long seg = (restante + 999) / 1000;
            ouvinte.etapa(Etapa.OS, Estado.ANDAMENTO, String.format("Flashed - first boot, waiting %d:%02d...", seg / 60, seg % 60));
            conferirCancelamento();
            Thread.sleep(Math.min(1000, restante));
        }

        String novoSerial = acharNoAdb(Etapa.OS);
        ouvinte.etapa(Etapa.OS, Estado.CONCLUIDA, "OS installed: " + scatter.getNomeSo());
        return novoSerial;
    }

    /* Espera o terminal aparecer no "sunmiboot devices"; se demorar, pede para reconectar o cabo (Refresh).
    vigiarAdb: o terminal acabou de receber o "reboot bootloader". Se ele sair do ADB e voltar no Android, o modo de
    gravação está bloqueado (sem a autorização EN_ROM_DL a ROM user reinicia normal): para com a explicação. */
    private void esperarSunmiboot(Sunmiboot sunmiboot, boolean vigiarAdb)
            throws IOException, InterruptedException, FalhaEtapa {
        refreshPedido = false;
        long inicio = System.currentTimeMillis();
        boolean pediuCabo = false;
        boolean saiuDoAdb = false;
        List<String> vistos = List.of();
        while (!contemSn(vistos = sunmiboot.dispositivos())) {
            if (vigiarAdb) {
                boolean noAdb = procurarNoAdb() != null;
                if (!noAdb) {
                    saiuDoAdb = true;
                } else if (saiuDoAdb) {
                    ouvinte.aguardandoRefresh(false);
                    throw new FalhaEtapa("The terminal rebooted into Android instead of sunmiboot mode. "
                            + "Nothing was written.");
                } else if (System.currentTimeMillis() - inicio > ESPERA_DESLIGAR_SEG * 1000L) {
                    throw new FalhaEtapa("The terminal did not reboot after \"adb reboot bootloader\". Nothing was written.");
                }
            }
            if (refreshPedido) {
                refreshPedido = false;
                ouvinte.log("[OS] Refresh: sunmiboot devices = " + (vistos.isEmpty() ? "none" : vistos));
                continue;
            }
            if (!pediuCabo && System.currentTimeMillis() - inicio > ESPERA_SUNMIBOOT_SEG * 1000L) {
                pediuCabo = true;
                ouvinte.log(">>> " + sn + " not found in sunmiboot mode (sunmiboot devices = "
                        + (vistos.isEmpty() ? "none" : vistos) + "). Reconnect the USB cable and click Refresh.");
                ouvinte.etapa(Etapa.OS, Estado.AVISO, "Not in sunmiboot mode - reconnect the USB cable and click Refresh");
                ouvinte.aguardandoRefresh(true);
            }
            dormir(2000);
        }
        ouvinte.aguardandoRefresh(false);
        ouvinte.log("[OS] Terminal " + sn + " is in sunmiboot mode.");
    }

    // Mensagem da falha; se nada foi gravado ainda, devolve o terminal ao SO antigo
    private String falhaGravacao(Sunmiboot sunmiboot, ScatterSunmiboot.Comando c, int feitos, int rc) throws IOException {
        String motivo = (rc == -1 ? "timeout" : "exit code " + rc);
        if (c.ehFlash() && feitos == 1) {
            ouvinte.log("[OS] Nothing was written: rebooting the terminal back to its current OS.");
            sunmiboot.rodar(60, linha -> ouvinte.log("[OS]   " + linha.trim()), "-s", sn, "reboot");
            return "Flashing " + c.particao() + " failed (" + motivo + "). Nothing was written; terminal rebooted.";
        }
        return "Flashing " + c.particao() + " failed (" + motivo + ") after " + (feitos - 1)
                + " partitions. The terminal was left in sunmiboot mode: run Start again to flash the whole OS.";
    }

    // ------------------------------------ 4. factory reset ------------------------------------

    private void etapaReset(String serial) throws IOException, InterruptedException, FactoryToolSunmi.Falha {
        ouvinte.etapa(Etapa.RESET, Estado.ANDAMENTO, "Running FactoryTool...");
        new FactoryToolSunmi(adb, serial, ouvinte::log, this::conferirCancelamento).executar(sn);

        // Depois do OK não há volta: o cancelamento não vale mais
        ouvinte.cancelavel(false);
        ouvinte.etapa(Etapa.RESET, Estado.ANDAMENTO, "Reset started - waiting for the terminal to disconnect...");
        long fim = System.currentTimeMillis() + ESPERA_DESLIGAR_SEG * 1000L;
        while (System.currentTimeMillis() < fim) {
            if (!adb.listarDispositivos().prontos.contains(serial)) {
                ouvinte.log("[RESET] Terminal disconnected: factory reset in progress.");
                ouvinte.etapa(Etapa.RESET, Estado.CONCLUIDA, "Factory reset in progress on the terminal");
                return;
            }
            Thread.sleep(1000);
        }
        ouvinte.log("[RESET] Terminal still connected after " + ESPERA_DESLIGAR_SEG + " s. Check its screen.");
        ouvinte.etapa(Etapa.RESET, Estado.AVISO, "OK tapped - terminal did not disconnect");
    }

    // ------------------------------------ utilitários ------------------------------------

    private void conferirCancelamento() throws InterruptedException {
        if (cancelado) {
            throw new InterruptedException();
        }
    }

    private void dormir(long ms) throws InterruptedException {
        long fim = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < fim) {
            conferirCancelamento();
            if (refreshPedido) {
                return;
            }
            Thread.sleep(Math.min(250, Math.max(1, fim - System.currentTimeMillis())));
        }
        conferirCancelamento();
    }
}

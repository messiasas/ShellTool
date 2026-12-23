package TelaPrincipal;

import conexao.DetectorSns;
import conexao.DetectorSns.SnDetectado;
import conexao.LocalizadorAdb;
import conexao.PreparoTerminalSunmi;
import conexao.PreparoTerminalSunmi.Estado;
import conexao.PreparoTerminalSunmi.Etapa;
import conexao.ScatterSunmiboot;
import conexao.Sunmiboot;
import model.PacoteTerminal;
import persistencia.Configuracao;
import persistencia.RepositorioPacotes;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Paths;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/* Aba "Prepare Terminals". À esquerda: SN do terminal, pacote, as etapas (debug, volta no ADB e factory reset)
com o sinal de cada uma e a saída. À direita: a aba "Package", onde o usuário monta e guarda os pacotes. */
public class PainelPrepararTerminais extends JPanel {

    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Configuracao configuracao;

    private final JLabel labelEstado = new JLabel(" ");
    private final JTextArea areaSaida = new JTextArea();

    // Lado esquerdo: terminal, pacote e execução
    // SNs detectados automaticamente (USB e ADB); o usuário só escolhe
    private final JComboBox<SnDetectado> boxSn = new JComboBox<>();
    private final JButton botaoDetectar = new JButton("Detect");
    private final DetectorSns detector = new DetectorSns();
    private volatile boolean detectando;
    private final JComboBox<PacoteTerminal> boxPacote = new JComboBox<>();
    private final JButton botaoIniciar = new JButton("Start");
    private final JButton botaoCancelar = new JButton("Cancel");
    private final JButton botaoRefresh = new JButton("Refresh");
    private final Map<Etapa, JLabel> iconesEtapa = new EnumMap<>(Etapa.class);
    private final Map<Etapa, JLabel> detalhesEtapa = new EnumMap<>(Etapa.class);
    // Play de cada etapa: roda dela até o fim, sem refazer as anteriores
    private final Map<Etapa, JButton> botoesPlay = new EnumMap<>(Etapa.class);
    private volatile PreparoTerminalSunmi preparoAtual;

    // Aba "Package": formulário
    private final JTextField campoNome = new JTextField();
    private final JRadioButton opcaoDebug = new JRadioButton("Debug");
    private final JRadioButton opcaoRelease = new JRadioButton("Release");
    private final JTextField campoOs = new JTextField();
    private final JTextField campoApp = new JTextField();
    private final JCheckBox caixaFactoryReset = new JCheckBox("Factory reset (automatic)");
    private final JButton botaoCriar = new JButton("Create package");

    // Aba "Package": pacotes criados, mostrados como bloquinhos na parte de baixo
    private final RepositorioPacotes repositorio = new RepositorioPacotes();
    private final List<PacoteTerminal> pacotes = new ArrayList<>();
    private final JPanel listaBlocos = new JPanel();

    public PainelPrepararTerminais(Configuracao configuracao) {
        super(new BorderLayout(0, 6));
        this.configuracao = configuracao;
        setBorder(BorderFactory.createEmptyBorder(8, 10, 10, 10));

        areaSaida.setEditable(false);
        areaSaida.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        TelaPrincipal.aplicarEstiloTerminal(areaSaida);
        JScrollPane scrollSaida = new JScrollPane(areaSaida);
        scrollSaida.setBorder(BorderFactory.createTitledBorder("Output"));

        JPanel topoEsquerdo = new JPanel(new BorderLayout(0, 6));
        topoEsquerdo.add(criarLinhaTerminal(), BorderLayout.NORTH);
        topoEsquerdo.add(criarPainelEtapas(), BorderLayout.CENTER);

        // Divisão vertical, como na aba Notebooks: terminal e saída à esquerda, abas de configuração à direita
        JPanel painelSaida = new JPanel(new BorderLayout(0, 6));
        painelSaida.add(topoEsquerdo, BorderLayout.NORTH);
        painelSaida.add(scrollSaida, BorderLayout.CENTER);
        painelSaida.setMinimumSize(new Dimension(200, 100));

        JTabbedPane abasConfiguracao = new JTabbedPane();
        abasConfiguracao.addTab("Package", criarPainelPackage());
        abasConfiguracao.setMinimumSize(new Dimension(280, 100));
        abasConfiguracao.setPreferredSize(new Dimension(380, 0));

        JSplitPane divisao = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, painelSaida, abasConfiguracao);
        divisao.setResizeWeight(1.0);
        divisao.setContinuousLayout(true);
        divisao.setBorder(null);

        add(divisao, BorderLayout.CENTER);

        carregarPacotes();
        limparEtapas(Etapa.ADB);
    }

    // ------------------------------- lado esquerdo: terminal e etapas -------------------------------

    // SN + pacote + Start/Cancel
    private JPanel criarLinhaTerminal() {
        JPanel linha = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        linha.add(new JLabel("SN: "));
        boxSn.setPrototypeDisplayValue(new SnDetectado("XXXXXXXXXXXXXXX", Set.of("USB, ADB")));
        boxSn.setToolTipText("Terminals connected by USB or on ADB (updated automatically every few seconds).");
        linha.add(boxSn);
        linha.add(Box.createHorizontalStrut(6));
        botaoDetectar.setToolTipText("Look for connected terminals now.");
        botaoDetectar.addActionListener(e -> detectarSns());
        linha.add(botaoDetectar);
        linha.add(Box.createHorizontalStrut(12));
        linha.add(new JLabel("Package: "));
        boxPacote.setPrototypeDisplayValue(new PacoteTerminal("XXXXXXXXXXXXXXXXXX", true, "", ""));
        boxPacote.setToolTipText("Package created in the Package tab.");
        linha.add(boxPacote);
        linha.add(Box.createHorizontalStrut(12));
        botaoIniciar.setToolTipText("Terminal on ADB -> EN_ROM_DL -> install OS -> factory reset -> APP_DEBUG (Debug packages) -> install application.");
        botaoIniciar.addActionListener(e -> iniciar());
        linha.add(botaoIniciar);
        linha.add(Box.createHorizontalStrut(8));
        botaoCancelar.setEnabled(false);
        botaoCancelar.addActionListener(e -> {
            PreparoTerminalSunmi p = preparoAtual;
            if (p != null) {
                p.cancelar();
                labelEstado.setText("Cancelling...");
            }
        });
        linha.add(botaoCancelar);
        linha.add(Box.createHorizontalStrut(8));
        botaoRefresh.setEnabled(false);
        botaoRefresh.setToolTipText("Enabled when the terminal is not found: reconnect the USB cable and click here.");
        botaoRefresh.addActionListener(e -> {
            PreparoTerminalSunmi p = preparoAtual;
            if (p != null) {
                p.pedirRefresh();
                log("Refresh requested.");
            }
        });
        linha.add(botaoRefresh);
        linha.add(Box.createHorizontalStrut(12));
        linha.add(labelEstado);

        // Atualiza a lista sozinha enquanto a aba está aberta e nada está rodando
        Timer timer = new Timer(5000, e -> {
            if (isShowing() && preparoAtual == null) {
                detectarSns();
            }
        });
        timer.setInitialDelay(500);
        timer.start();
        return linha;
    }

    // Uma linha por etapa: sinal, nome e detalhe; a etapa do ADB tem o Refresh
    private JPanel criarPainelEtapas() {
        JPanel painel = new JPanel(new GridBagLayout());
        painel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("Steps"), BorderFactory.createEmptyBorder(2, 6, 4, 6)));
        GridBagConstraints g = new GridBagConstraints();
        g.anchor = GridBagConstraints.WEST;
        g.insets = new Insets(3, 0, 3, 8);

        String[] nomes = {"1. Terminal on ADB", "2. ROM download", "3. Install OS", "4. Factory reset", "5. Debug",
                "6. Install application"};
        Etapa[] etapas = Etapa.values();
        for (int i = 0; i < etapas.length; i++) {
            Etapa etapa = etapas[i];
            JButton play = new JButton(new IconePlay());
            play.setMargin(new Insets(1, 3, 1, 3));
            play.setFocusable(false);
            play.setToolTipText("Run from \"" + nomes[i].substring(3) + "\" to the end, without repeating the previous steps.");
            play.addActionListener(e -> iniciar(etapa));
            botoesPlay.put(etapa, play);
            JLabel icone = new JLabel();
            JLabel nome = new JLabel(nomes[i]);
            nome.setFont(nome.getFont().deriveFont(Font.BOLD));
            JLabel detalhe = new JLabel(" ");
            detalhe.setForeground(new Color(80, 80, 80));
            iconesEtapa.put(etapa, icone);
            detalhesEtapa.put(etapa, detalhe);

            g.gridy = i;
            g.gridx = 0;
            g.weightx = 0;
            painel.add(play, g);
            g.gridx = 1;
            painel.add(icone, g);
            g.gridx = 2;
            painel.add(nome, g);
            g.gridx = 3;
            g.weightx = 1;
            g.fill = GridBagConstraints.HORIZONTAL;
            painel.add(detalhe, g);
            g.fill = GridBagConstraints.NONE;
        }
        return painel;
    }

    // Limpa a etapa "inicio" e as seguintes; as anteriores mantêm o resultado da execução passada
    private void limparEtapas(Etapa inicio) {
        for (Etapa e : Etapa.values()) {
            if (e.ordinal() >= inicio.ordinal()) {
                mostrarEtapa(e, Estado.PENDENTE, " ");
            }
        }
    }

    // Triângulo verde pequeno dos botões de play
    private static class IconePlay implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(c.isEnabled() ? new Color(46, 140, 70) : new Color(170, 170, 170));
            g2.fillPolygon(new int[]{x + 2, x + 2, x + 10}, new int[]{y + 1, y + 11, y + 6}, 3);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return 12;
        }

        @Override
        public int getIconHeight() {
            return 12;
        }
    }

    private void mostrarEtapa(Etapa etapa, Estado estado, String detalhe) {
        iconesEtapa.get(etapa).setIcon(new IconeEtapa(estado));
        JLabel label = detalhesEtapa.get(etapa);
        label.setText(detalhe == null || detalhe.isEmpty() ? " " : detalhe);
        label.setToolTipText(detalhe);
    }

    private void log(String texto) {
        areaSaida.append(LocalTime.now().format(HORA) + "  " + texto + "\n");
        areaSaida.setCaretPosition(areaSaida.getDocument().getLength());
    }

    private void iniciar() {
        iniciar(Etapa.ADB);
    }

    private void iniciar(Etapa inicio) {
        if (preparoAtual != null) {
            return;
        }
        SnDetectado escolhido = (SnDetectado) boxSn.getSelectedItem();
        if (escolhido == null) {
            JOptionPane.showMessageDialog(this,
                    "No terminal found. Connect the terminal by USB and click Detect.",
                    "Prepare Terminals", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String sn = escolhido.sn;
        PacoteTerminal pacote = (PacoteTerminal) boxPacote.getSelectedItem();
        if (pacote == null) {
            JOptionPane.showMessageDialog(this, "Create a package in the Package tab and select it.",
                    "Prepare Terminals", JOptionPane.WARNING_MESSAGE);
            return;
        }

        limparEtapas(inicio);
        if (areaSaida.getDocument().getLength() > 0) {
            areaSaida.append("\n");
        }
        log("=== Prepare terminal " + sn + " | package " + pacote.getNome() + " (" + pacote.getModo() + ")"
                + (inicio == Etapa.ADB ? "" : " | from step " + (inicio.ordinal() + 1)) + " ===");

        String adb = LocalizadorAdb.resolver(configuracao.getAdb());
        String sunmiboot = Sunmiboot.localizar(configuracao.getSunmiboot());
        if (sunmiboot == null) {
            sunmiboot = escolherSunmiboot();
            if (sunmiboot == null) {
                log("sunmiboot.exe not selected: nothing was done.");
                return;
            }
        }
        PreparoTerminalSunmi preparo = new PreparoTerminalSunmi(adb, sunmiboot, sn,
                Paths.get(pacote.getArquivoOs()), pacote.isDebug(),
                pacote.getArquivoApp().isBlank() ? null : Paths.get(pacote.getArquivoApp()), new OuvinteTela());
        preparoAtual = preparo;
        emExecucao(true);
        labelEstado.setText("Running...");

        Thread t = new Thread(() -> {
            boolean ok = preparo.executar(inicio);
            SwingUtilities.invokeLater(() -> {
                preparoAtual = null;
                emExecucao(false);
                labelEstado.setText(ok ? "Done" : "Stopped");
                log(ok ? "=== Finished ===" : "=== Stopped ===");
            });
        }, "prepare-terminal");
        t.setDaemon(true);
        t.start();
    }

    // sunmiboot.exe não foi achado: o usuário aponta onde ele está e o caminho vai para o config.txt
    private String escolherSunmiboot() {
        JOptionPane.showMessageDialog(this,
                "sunmiboot.exe (used to flash the OS) was not found.\n\n"
                        + "Select it in the next window. It comes with the Sunmi tools,\n"
                        + "e.g. SunmiDownloader or SunmiUpdate.",
                "sunmiboot.exe", JOptionPane.INFORMATION_MESSAGE);
        JFileChooser seletor = new JFileChooser();
        seletor.setFileFilter(new FileNameExtensionFilter("sunmiboot.exe", "exe"));
        if (seletor.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        String caminho = seletor.getSelectedFile().getAbsolutePath();
        try {
            configuracao.setSunmiboot(caminho);
        } catch (IOException ex) {
            log("Could not save config.txt: " + ex.getMessage());
        }
        return caminho;
    }

    // Procura os SNs fora da EDT e atualiza a caixa, mantendo o SN escolhido se ele ainda estiver lá
    private void detectarSns() {
        if (detectando) {
            return;
        }
        detectando = true;
        String adb = LocalizadorAdb.resolver(configuracao.getAdb());
        Thread t = new Thread(() -> {
            List<SnDetectado> lista;
            try {
                lista = detector.detectar(adb);
            } finally {
                detectando = false;
            }
            SwingUtilities.invokeLater(() -> atualizarSns(lista));
        }, "detect-sn");
        t.setDaemon(true);
        t.start();
    }

    private void atualizarSns(List<SnDetectado> lista) {
        if (preparoAtual != null) {
            return;
        }
        SnDetectado escolhido = (SnDetectado) boxSn.getSelectedItem();
        List<SnDetectado> atuais = new ArrayList<>();
        for (int i = 0; i < boxSn.getItemCount(); i++) {
            atuais.add(boxSn.getItemAt(i));
        }
        // Só refaz a lista se algo mudou, para não fechar a caixa enquanto o usuário escolhe
        boolean igual = atuais.size() == lista.size();
        for (int i = 0; igual && i < lista.size(); i++) {
            igual = atuais.get(i).sn.equals(lista.get(i).sn) && atuais.get(i).origens.equals(lista.get(i).origens);
        }
        if (igual) {
            return;
        }
        boxSn.removeAllItems();
        for (SnDetectado s : lista) {
            boxSn.addItem(s);
        }
        if (escolhido != null && lista.contains(escolhido)) {
            boxSn.setSelectedItem(lista.get(lista.indexOf(escolhido)));
        }
    }

    private void emExecucao(boolean rodando) {
        botaoIniciar.setEnabled(!rodando);
        for (JButton play : botoesPlay.values()) {
            play.setEnabled(!rodando);
        }
        botaoCancelar.setEnabled(rodando);
        boxSn.setEnabled(!rodando);
        botaoDetectar.setEnabled(!rodando);
        boxPacote.setEnabled(!rodando);
        if (!rodando) {
            botaoRefresh.setEnabled(false);
        }
    }

    // Recebe os avisos do fluxo (thread própria) e repassa para a EDT
    private class OuvinteTela implements PreparoTerminalSunmi.Ouvinte {
        @Override
        public void log(String texto) {
            SwingUtilities.invokeLater(() -> PainelPrepararTerminais.this.log(texto));
        }

        @Override
        public void etapa(Etapa etapa, Estado estado, String detalhe) {
            SwingUtilities.invokeLater(() -> mostrarEtapa(etapa, estado, detalhe));
        }

        @Override
        public void aguardandoRefresh(boolean aguardando) {
            SwingUtilities.invokeLater(() -> botaoRefresh.setEnabled(aguardando));
        }

        @Override
        public void cancelavel(boolean cancelavel) {
            SwingUtilities.invokeLater(() -> botaoCancelar.setEnabled(cancelavel && preparoAtual != null));
        }

        @Override
        public boolean pedirAbrirAuthTool(String mensagem) {
            boolean[] ok = new boolean[1];
            try {
                SwingUtilities.invokeAndWait(() -> ok[0] = JOptionPane.showConfirmDialog(PainelPrepararTerminais.this,
                        mensagem, "SunmiAuthTool", JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.INFORMATION_MESSAGE) == JOptionPane.OK_OPTION);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (InvocationTargetException e) {
                return false;
            }
            return ok[0];
        }
    }

    // ------------------------------- aba Package -------------------------------

    // Aba "Package": formulário em cima e, embaixo, os pacotes já criados
    private JPanel criarPainelPackage() {
        JPanel painel = new JPanel(new BorderLayout(0, 8));
        painel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        painel.add(criarFormulario(), BorderLayout.NORTH);

        listaBlocos.setLayout(new BoxLayout(listaBlocos, BoxLayout.Y_AXIS));
        // Mantém os bloquinhos no topo da lista, sem esticar
        JPanel envoltorio = new JPanel(new BorderLayout());
        envoltorio.add(listaBlocos, BorderLayout.NORTH);
        JScrollPane scrollBlocos = new JScrollPane(envoltorio);
        scrollBlocos.setBorder(BorderFactory.createTitledBorder("Packages"));
        scrollBlocos.getVerticalScrollBar().setUnitIncrement(16);
        painel.add(scrollBlocos, BorderLayout.CENTER);
        return painel;
    }

    private JPanel criarFormulario() {
        JPanel painel = new JPanel(new GridBagLayout());
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = 0;
        g.weightx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.anchor = GridBagConstraints.NORTHWEST;
        g.insets = new Insets(0, 0, 4, 0);

        // Nome do pacote
        painel.add(new JLabel("Package name:"), g);
        g.gridy++;
        painel.add(campoNome, g);

        // Modo do terminal ao fim do processo
        g.gridy++;
        g.insets = new Insets(10, 0, 4, 0);
        painel.add(new JLabel("Mode:"), g);
        g.gridy++;
        g.insets = new Insets(0, 0, 4, 0);
        ButtonGroup grupoModo = new ButtonGroup();
        grupoModo.add(opcaoDebug);
        grupoModo.add(opcaoRelease);
        opcaoDebug.setSelected(true);
        opcaoDebug.setToolTipText("Terminal stays in debug mode (ADB enabled).");
        opcaoRelease.setToolTipText("Terminal ends in release mode (ADB disabled).");
        JPanel linhaModo = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        linhaModo.add(opcaoDebug);
        linhaModo.add(Box.createHorizontalStrut(16));
        linhaModo.add(opcaoRelease);
        painel.add(linhaModo, g);

        // Pacote do sistema operacional
        g.gridy++;
        g.insets = new Insets(10, 0, 4, 0);
        painel.add(new JLabel("Terminal OS (" + ScatterSunmiboot.NOME_ARQUIVO + "):"), g);
        g.gridy++;
        g.insets = new Insets(0, 0, 4, 0);
        campoOs.setToolTipText("The " + ScatterSunmiboot.NOME_ARQUIVO + " inside the unzipped OS folder "
                + "(the .img files must be in the same folder).");
        painel.add(linhaArquivo(campoOs, ScatterSunmiboot.NOME_ARQUIVO, "txt"), g);

        // Factory reset: sempre feito, automaticamente
        g.gridy++;
        g.insets = new Insets(10, 0, 4, 0);
        caixaFactoryReset.setSelected(true);
        caixaFactoryReset.setEnabled(false);
        caixaFactoryReset.setToolTipText("The factory reset is always done automatically.");
        painel.add(caixaFactoryReset, g);

        // Aplicação instalada no fim do processo
        g.gridy++;
        painel.add(new JLabel("Application to install at the end (.apk, optional, Debug only):"), g);
        g.gridy++;
        g.insets = new Insets(0, 0, 4, 0);
        painel.add(linhaArquivo(campoApp, "Application (.apk)", "apk"), g);

        // Botão que guarda o pacote
        g.gridy++;
        g.insets = new Insets(10, 0, 0, 0);
        g.fill = GridBagConstraints.NONE;
        botaoCriar.setToolTipText("Saves this package in the list below.");
        botaoCriar.addActionListener(e -> criarPacote());
        painel.add(botaoCriar, g);
        return painel;
    }

    // Campo de caminho + botão "Browse..." que abre um seletor filtrado pela extensão
    private JPanel linhaArquivo(JTextField campo, String descricao, String extensao) {
        JButton botao = new JButton("Browse...");
        botao.addActionListener(e -> {
            JFileChooser seletor = new JFileChooser();
            seletor.setFileFilter(new FileNameExtensionFilter(descricao, extensao));
            String atual = campo.getText().trim();
            if (!atual.isEmpty()) {
                seletor.setSelectedFile(new File(atual));
            }
            if (seletor.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                campo.setText(seletor.getSelectedFile().getAbsolutePath());
            }
        });
        JPanel linha = new JPanel(new BorderLayout(6, 0));
        linha.add(campo, BorderLayout.CENTER);
        linha.add(botao, BorderLayout.EAST);
        return linha;
    }

    // Confere o formulário, guarda o pacote no pacotes.json e mostra o bloquinho
    private void criarPacote() {
        String nome = campoNome.getText().trim();
        String os = campoOs.getText().trim();
        String app = campoApp.getText().trim();

        if (nome.isEmpty()) {
            avisar("Enter the package name.", campoNome);
            return;
        }
        for (PacoteTerminal p : pacotes) {
            if (p.getNome().equalsIgnoreCase(nome)) {
                avisar("A package named \"" + p.getNome() + "\" already exists.", campoNome);
                return;
            }
        }
        if (os.isEmpty()) {
            avisar("Choose the terminal OS (" + ScatterSunmiboot.NOME_ARQUIVO + ").", campoOs);
            return;
        }
        if (!new File(os).getName().equalsIgnoreCase(ScatterSunmiboot.NOME_ARQUIVO)) {
            avisar("The terminal OS must be the " + ScatterSunmiboot.NOME_ARQUIVO
                    + " file inside the unzipped OS folder.", campoOs);
            return;
        }
        // Confere os comandos e se todas as imagens estão na pasta
        try {
            ScatterSunmiboot.ler(Paths.get(os));
        } catch (IOException | RuntimeException ex) {
            avisar("Invalid OS:\n" + ex.getMessage(), campoOs);
            return;
        }
        if (!app.isEmpty() && !new File(app).isFile()) {
            avisar("Application file not found:\n" + app, campoApp);
            return;
        }

        PacoteTerminal pacote = new PacoteTerminal(nome, opcaoDebug.isSelected(), os, app);
        pacotes.add(pacote);
        if (!gravarPacotes()) {
            pacotes.remove(pacote);
            return;
        }
        atualizarBlocos();
        limparFormulario();
    }

    private void excluirPacote(PacoteTerminal pacote) {
        int resposta = JOptionPane.showConfirmDialog(this,
                "Delete the package \"" + pacote.getNome() + "\"?", "Delete package",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (resposta != JOptionPane.YES_OPTION) {
            return;
        }
        int posicao = pacotes.indexOf(pacote);
        pacotes.remove(posicao);
        if (!gravarPacotes()) {
            pacotes.add(posicao, pacote);
            return;
        }
        atualizarBlocos();
    }

    private void carregarPacotes() {
        try {
            pacotes.clear();
            pacotes.addAll(repositorio.carregar());
        } catch (IOException ex) {
            areaSaida.append("Error reading the packages file:\n" + ex.getMessage() + "\n");
        }
        atualizarBlocos();
    }

    private boolean gravarPacotes() {
        try {
            repositorio.salvar(pacotes);
            return true;
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Error saving the packages file:\n" + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    private void limparFormulario() {
        campoNome.setText("");
        opcaoDebug.setSelected(true);
        campoOs.setText("");
        campoApp.setText("");
    }

    private void avisar(String mensagem, JComponent campo) {
        JOptionPane.showMessageDialog(this, mensagem, "Create package", JOptionPane.WARNING_MESSAGE);
        campo.requestFocusInWindow();
    }

    // Refaz a lista de bloquinhos a partir dos pacotes guardados
    private void atualizarBlocos() {
        // Lista do lado esquerdo, mantendo o pacote escolhido quando ele ainda existe
        PacoteTerminal escolhido = (PacoteTerminal) boxPacote.getSelectedItem();
        boxPacote.removeAllItems();
        for (PacoteTerminal p : pacotes) {
            boxPacote.addItem(p);
        }
        if (escolhido != null && pacotes.contains(escolhido)) {
            boxPacote.setSelectedItem(escolhido);
        }

        listaBlocos.removeAll();
        if (pacotes.isEmpty()) {
            JLabel vazio = new JLabel("No packages yet.");
            vazio.setForeground(Color.GRAY);
            vazio.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
            vazio.setAlignmentX(Component.LEFT_ALIGNMENT);
            listaBlocos.add(vazio);
        }
        for (PacoteTerminal p : pacotes) {
            JPanel bloco = criarBloco(p);
            bloco.setAlignmentX(Component.LEFT_ALIGNMENT);
            listaBlocos.add(bloco);
            listaBlocos.add(Box.createVerticalStrut(6));
        }
        listaBlocos.revalidate();
        listaBlocos.repaint();
    }

    // Um bloquinho: nome em destaque, modo, OS, aplicação e o botão de excluir
    private JPanel criarBloco(PacoteTerminal p) {
        JPanel bloco = new JPanel(new BorderLayout(8, 0));
        bloco.setBackground(Color.WHITE);
        bloco.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(200, 200, 200)),
                BorderFactory.createEmptyBorder(6, 8, 6, 6)));

        JPanel textos = new JPanel();
        textos.setOpaque(false);
        textos.setLayout(new BoxLayout(textos, BoxLayout.Y_AXIS));
        JLabel nome = new JLabel(p.getNome());
        nome.setFont(nome.getFont().deriveFont(Font.BOLD));
        textos.add(nome);
        textos.add(linhaBloco("Mode: " + p.getModo(), null));
        textos.add(linhaBloco("OS: " + PacoteTerminal.nomeDoSo(p.getArquivoOs()), p.getArquivoOs()));
        String app = p.getArquivoApp().isEmpty() ? "none" : PacoteTerminal.nomeDoArquivo(p.getArquivoApp());
        textos.add(linhaBloco("App: " + app, p.getArquivoApp().isEmpty() ? null : p.getArquivoApp()));
        textos.add(linhaBloco("Factory reset: automatic", null));
        bloco.add(textos, BorderLayout.CENTER);

        JButton botaoExcluir = new JButton("Delete");
        botaoExcluir.setToolTipText("Delete this package");
        botaoExcluir.addActionListener(e -> excluirPacote(p));
        JPanel coluna = new JPanel(new BorderLayout());
        coluna.setOpaque(false);
        coluna.add(botaoExcluir, BorderLayout.NORTH);
        bloco.add(coluna, BorderLayout.EAST);

        bloco.setMaximumSize(new Dimension(Integer.MAX_VALUE, bloco.getPreferredSize().height));
        return bloco;
    }

    // Linha de texto do bloquinho; o caminho completo aparece ao passar o mouse
    private static JLabel linhaBloco(String texto, String dica) {
        JLabel label = new JLabel(texto);
        label.setForeground(new Color(70, 70, 70));
        label.setToolTipText(dica);
        return label;
    }

    public List<PacoteTerminal> getPacotes() {
        return List.copyOf(pacotes);
    }
}

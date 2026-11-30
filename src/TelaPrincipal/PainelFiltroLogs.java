package TelaPrincipal;

import avaliacao.MotorFiltroLogs;
import avaliacao.ResumoFiltroLogs;
import avaliacao.TesteFiltroLogs;
import avaliacao.VereditoFiltroLogs;
import conexao.LeitorLinhas;
import conexao.MonitorLogcat;
import model.ConjuntoRegrasLog;
import model.LogEvent;
import model.Plataforma;
import model.Severidade;
import persistencia.LeitorRegrasLog;
import persistencia.RegrasFilterLogs;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/* Aba "Filter Logs": acompanha o logcat de um terminal Prolin ao vivo (MonitorLogcat) ou analisa um log
salvo no PC, com o mesmo motor, e mostra os avisos, os contadores e, ao fim, o resumo e o veredito do teste. */
public class PainelFiltroLogs extends JPanel {

    private static final Color COR_ALERT = new Color(198, 40, 40);
    private static final Color COR_WARNING = new Color(255, 193, 7);
    private static final Color COR_INFO = new Color(84, 110, 122);

    // Dados da barra de conexão da TelaPrincipal (IP, porta, login e plataforma escolhida)
    private final Supplier<Plataforma> plataforma;
    private final Supplier<String> host;
    private final Supplier<String> porta;
    private final Supplier<String> login;

    private final RegrasFilterLogs arquivoRegras = new RegrasFilterLogs();

    private final JComboBox<TesteFiltroLogs> boxTeste = new JComboBox<>(TesteFiltroLogs.values());
    private final JButton botaoIniciar = new JButton("Start");
    private final JButton botaoParar = new JButton("Stop");
    private final JButton botaoAnalisar = new JButton("Analyze file...");
    private final JButton botaoRestaurar = new JButton("Restore default rules");
    private final JLabel labelEstado = new JLabel(" ");
    private final JLabel labelVeredito = new JLabel(" ");
    private final JLabel labelAlert = contador();
    private final JLabel labelWarning = contador();
    private final JLabel labelInfo = contador();

    private final ModeloEventos modelo = new ModeloEventos();
    private final JTable tabela = new JTable(modelo);
    private final JTextArea areaContexto = areaTexto();
    private final JTextArea areaResumo = areaTexto();
    private final JTabbedPane abasDetalhe = new JTabbedPane();

    // Todos os eventos da última captura/análise; a tabela mostra só os do teste escolhido
    private final List<LogEvent> todosEventos = new ArrayList<>();
    private final Set<LogEvent> jaRecebidos = Collections.newSetFromMap(new IdentityHashMap<>());
    private MotorFiltroLogs motorAtual;
    private MonitorLogcat monitor;
    private SwingWorker<Void, LogEvent> analise;
    private List<String> problemasMostrados = List.of();

    public PainelFiltroLogs(Supplier<Plataforma> plataforma, Supplier<String> host,
                            Supplier<String> porta, Supplier<String> login) {
        super(new BorderLayout(0, 6));
        this.plataforma = plataforma;
        this.host = host;
        this.porta = porta;
        this.login = login;
        setBorder(BorderFactory.createEmptyBorder(8, 10, 10, 10));

        JPanel linhaComandos = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        linhaComandos.add(new JLabel("Test: "));
        boxTeste.setToolTipText("Each test looks only at the events of its category. General Monitoring shows all.");
        linhaComandos.add(boxTeste);
        linhaComandos.add(Box.createHorizontalStrut(10));
        botaoIniciar.setToolTipText("Prolin only: opens a second Telnet session, clears logcat and follows it live.");
        linhaComandos.add(botaoIniciar);
        linhaComandos.add(Box.createHorizontalStrut(10));
        botaoParar.setEnabled(false);
        linhaComandos.add(botaoParar);
        linhaComandos.add(Box.createHorizontalStrut(10));
        botaoAnalisar.setToolTipText("Runs the same rules over a log saved on this PC (offline).");
        linhaComandos.add(botaoAnalisar);
        linhaComandos.add(Box.createHorizontalStrut(20));
        botaoRestaurar.setToolTipText("Overwrites " + arquivoRegras.getArquivo() + " with the default rules.");
        linhaComandos.add(botaoRestaurar);

        JPanel linhaContadores = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        linhaContadores.add(labelAlert);
        linhaContadores.add(Box.createHorizontalStrut(6));
        linhaContadores.add(labelWarning);
        linhaContadores.add(Box.createHorizontalStrut(6));
        linhaContadores.add(labelInfo);
        linhaContadores.add(Box.createHorizontalStrut(20));
        labelVeredito.setFont(labelVeredito.getFont().deriveFont(Font.BOLD, 14f));
        linhaContadores.add(labelVeredito);
        linhaContadores.add(Box.createHorizontalStrut(20));
        linhaContadores.add(labelEstado);

        JPanel topo = new JPanel(new GridLayout(0, 1, 0, 6));
        topo.add(linhaComandos);
        topo.add(linhaContadores);
        add(topo, BorderLayout.NORTH);

        tabela.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        tabela.setRowHeight(22);
        tabela.getColumnModel().getColumn(1).setCellRenderer(new RendererSeveridade());
        int[] larguras = {130, 80, 140, 330, 500, 40};
        for (int i = 0; i < larguras.length; i++) {
            tabela.getColumnModel().getColumn(i).setPreferredWidth(larguras[i]);
        }
        tabela.getColumnModel().getColumn(5).setMaxWidth(60);
        tabela.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                mostrarContexto();
            }
        });

        abasDetalhe.addTab("Context", new JScrollPane(areaContexto));
        abasDetalhe.addTab("Summary", new JScrollPane(areaResumo));
        areaContexto.setText("Click an event to see the log lines around it.");

        JScrollPane scrollTabela = new JScrollPane(tabela);
        scrollTabela.setPreferredSize(new Dimension(400, 280));
        abasDetalhe.setPreferredSize(new Dimension(400, 240));
        JSplitPane divisao = new JSplitPane(JSplitPane.VERTICAL_SPLIT, scrollTabela, abasDetalhe);
        divisao.setResizeWeight(0.55);
        divisao.setContinuousLayout(true);
        add(divisao, BorderLayout.CENTER);

        botaoIniciar.addActionListener(e -> iniciar());
        botaoParar.addActionListener(e -> parar());
        botaoAnalisar.addActionListener(e -> analisarArquivo());
        botaoRestaurar.addActionListener(e -> restaurarRegras());
        boxTeste.addActionListener(e -> aoTrocarTeste());

        atualizarContadores();
    }

    // ------------------------------------------------------------------ captura ao vivo

    private void iniciar() {
        if (ocupado()) {
            return;
        }
        if (plataforma.get() != Plataforma.PROLIN) {
            JOptionPane.showMessageDialog(this,
                    "Live Filter Logs is available only for Prolin terminals.\n"
                            + "Select the Prolin platform, or use \"Analyze file...\" for a saved log.",
                    "Filter Logs", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String ip = host.get().trim();
        if (ip.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Enter the terminal IP in the bar at the top.");
            return;
        }
        int numeroPorta;
        try {
            numeroPorta = Integer.parseInt(porta.get().trim());
        } catch (NumberFormatException ex) {
            JOptionPane.showMessageDialog(this, "Invalid port.");
            return;
        }
        ConjuntoRegrasLog regras = carregarRegras();
        if (regras == null) {
            return;
        }

        limpar();
        motorAtual = new MotorFiltroLogs(regras, true);
        monitor = new MonitorLogcat(ip, numeroPorta, login.get(), motorAtual, new MonitorLogcat.Ouvinte() {
            @Override
            public void aoMudarEstado(String texto) {
                labelEstado.setText(texto);
            }

            @Override
            public void aoReceberEventos(List<LogEvent> eventos) {
                receber(eventos);
            }

            @Override
            public void aoTerminar(String erro) {
                aoTerminarCaptura(erro);
            }
        });
        labelEstado.setText("Starting...");
        atualizarBotoes();
        monitor.execute();
    }

    private void parar() {
        if (monitor != null) {
            labelEstado.setText("Stopping...");
            botaoParar.setEnabled(false);
            monitor.parar();
        }
    }

    private void aoTerminarCaptura(String erro) {
        MonitorLogcat terminado = monitor;
        monitor = null;
        atualizarBotoes();
        if (erro != null && !terminado.isCapturando()) {
            labelEstado.setText("Not started.");
            JOptionPane.showMessageDialog(this, erro, "Filter Logs", JOptionPane.ERROR_MESSAGE);
            return;
        }
        labelEstado.setText(erro == null ? "Capture stopped." : "Capture ended: connection lost.");
        mostrarResumo();
        if (erro != null) {
            JOptionPane.showMessageDialog(this, erro + "\n\nThe summary covers what was captured until then.",
                    "Filter Logs", JOptionPane.WARNING_MESSAGE);
        }
    }

    // ------------------------------------------------------------------ análise de arquivo

    private void analisarArquivo() {
        if (ocupado()) {
            return;
        }
        JFileChooser seletor = new JFileChooser();
        seletor.setDialogTitle("Analyze log file");
        if (seletor.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        analisar(seletor.getSelectedFile().toPath());
    }

    void analisar(Path caminho) {
        ConjuntoRegrasLog regras = carregarRegras();
        if (regras == null) {
            return;
        }

        limpar();
        MotorFiltroLogs motor = new MotorFiltroLogs(regras, false);
        motorAtual = motor;
        labelEstado.setText("Analyzing " + caminho.getFileName() + "...");

        // Mesma leitura por bytes do monitor ao vivo: fim de linha \n, \r ou \r\n; UTF-8 com fallback Latin-1
        analise = new SwingWorker<>() {
            @Override
            protected Void doInBackground() throws Exception {
                LeitorLinhas leitor = new LeitorLinhas();
                byte[] buffer = new byte[64 * 1024];
                try (InputStream in = Files.newInputStream(caminho)) {
                    int lidos;
                    while ((lidos = in.read(buffer)) != -1) {
                        for (String linha : leitor.receber(buffer, lidos)) {
                            publicarSeHouver(motor.processar(linha));
                        }
                    }
                }
                String resto = leitor.esvaziar();
                if (resto != null) {
                    publicarSeHouver(motor.processar(resto));
                }
                return null;
            }

            private void publicarSeHouver(List<LogEvent> eventos) {
                if (!eventos.isEmpty()) {
                    publish(eventos.toArray(new LogEvent[0]));
                }
            }

            @Override
            protected void process(List<LogEvent> eventos) {
                receber(eventos);
            }

            @Override
            protected void done() {
                analise = null;
                atualizarBotoes();
                try {
                    get();
                    labelEstado.setText("File analyzed: " + caminho.getFileName()
                            + " (" + motor.getLinhasLidas() + " lines).");
                    mostrarResumo();
                } catch (Exception ex) {
                    Throwable causa = ex.getCause() == null ? ex : ex.getCause();
                    labelEstado.setText("Analysis failed.");
                    JOptionPane.showMessageDialog(PainelFiltroLogs.this,
                            "Could not read the file:\n" + caminho + "\n\n" + causa.getMessage(),
                            "Analyze file", JOptionPane.ERROR_MESSAGE);
                }
            }
        };
        atualizarBotoes();
        analise.execute();
    }

    // ------------------------------------------------------------------ regras

    // Lê a cópia da pasta de dados. JSON ilegível = não inicia; regras descartadas = avisa e segue
    private ConjuntoRegrasLog carregarRegras() {
        ConjuntoRegrasLog regras;
        try {
            regras = LeitorRegrasLog.lerArquivoDoUsuario();
        } catch (IOException ex) {
            int escolha = JOptionPane.showConfirmDialog(this,
                    "Could not read the rules file:\n" + arquivoRegras.getArquivo() + "\n\n" + ex.getMessage()
                            + "\n\nFix the file, or click Yes to restore the default rules now.",
                    "Filter Logs rules", JOptionPane.YES_NO_OPTION, JOptionPane.ERROR_MESSAGE);
            if (escolha == JOptionPane.YES_OPTION && restaurarSemPerguntar()) {
                return carregarRegras();
            }
            return null;
        }
        if (!regras.problemas.isEmpty() && !regras.problemas.equals(problemasMostrados)) {
            problemasMostrados = new ArrayList<>(regras.problemas);
            JTextArea lista = areaTexto();
            lista.setText(String.join("\n", regras.problemas));
            lista.setRows(Math.min(12, regras.problemas.size() + 1));
            lista.setColumns(90);
            JPanel painel = new JPanel(new BorderLayout(0, 8));
            painel.add(new JLabel("Some entries of the rules file were discarded; the other rules will be used."),
                    BorderLayout.NORTH);
            painel.add(new JScrollPane(lista), BorderLayout.CENTER);
            painel.add(new JLabel("File: " + arquivoRegras.getArquivo()), BorderLayout.SOUTH);
            JOptionPane.showMessageDialog(this, painel, "Filter Logs rules", JOptionPane.WARNING_MESSAGE);
        }
        return regras;
    }

    private void restaurarRegras() {
        int escolha = JOptionPane.showConfirmDialog(this,
                "Overwrite the rules file with the default rules?\n" + arquivoRegras.getArquivo()
                        + "\n\nAny change you made to this file will be lost.",
                "Restore default rules", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (escolha == JOptionPane.YES_OPTION && restaurarSemPerguntar()) {
            problemasMostrados = List.of();
            JOptionPane.showMessageDialog(this, "Default rules restored.\nThey will be used on the next Start or Analyze.");
        }
    }

    private boolean restaurarSemPerguntar() {
        try {
            arquivoRegras.restaurarPadrao();
            return true;
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Could not restore the default rules:\n" + ex.getMessage(),
                    "Restore default rules", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    // ------------------------------------------------------------------ eventos na tela

    private void receber(List<LogEvent> eventos) {
        TesteFiltroLogs teste = testeSelecionado();
        boolean seguirFim = tabela.getSelectedRow() < 0;
        for (LogEvent e : eventos) {
            if (jaRecebidos.add(e)) {
                todosEventos.add(e);
                if (teste.inclui(e)) {
                    modelo.adicionar(e);
                }
            } else {
                // Evento agrupado (group_seconds) que ganhou mais uma ocorrência
                modelo.atualizar(e);
            }
        }
        atualizarContadores();
        if (seguirFim && modelo.getRowCount() > 0) {
            int ultima = modelo.getRowCount() - 1;
            tabela.scrollRectToVisible(tabela.getCellRect(ultima, 0, true));
        }
    }

    private void aoTrocarTeste() {
        modelo.definir(filtrar(testeSelecionado()));
        atualizarContadores();
        if (!ocupado() && motorAtual != null) {
            mostrarResumo();
        }
    }

    private List<LogEvent> filtrar(TesteFiltroLogs teste) {
        List<LogEvent> visiveis = new ArrayList<>();
        for (LogEvent e : todosEventos) {
            if (teste.inclui(e)) {
                visiveis.add(e);
            }
        }
        return visiveis;
    }

    private void mostrarResumo() {
        ResumoFiltroLogs resumo = ResumoFiltroLogs.calcular(testeSelecionado(), todosEventos, motorAtual);
        areaResumo.setText(resumo.texto());
        areaResumo.setCaretPosition(0);
        abasDetalhe.setSelectedIndex(1);
        VereditoFiltroLogs v = resumo.getVeredito();
        labelVeredito.setText("Verdict: " + v);
        labelVeredito.setForeground(v.getCor());
    }

    private void mostrarContexto() {
        int linha = tabela.getSelectedRow();
        if (linha < 0) {
            return;
        }
        LogEvent e = modelo.get(tabela.convertRowIndexToModel(linha));
        StringBuilder t = new StringBuilder();
        t.append(e.getIdRegra()).append("  ").append(e.getNomeExibicao()).append("  [").append(e.getSeveridade())
                .append(", ").append(TesteFiltroLogs.nomeCategoria(e.getCategoria())).append("]\n");
        t.append("Action: ").append(e.getAcao()).append('\n');
        if (e.getContador() > 1) {
            t.append("Repeated ").append(e.getContador()).append(" times (grouped).\n");
        }
        if (e.isConsequenciaQueda()) {
            t.append("Happened right after a data session drop: not counted in the IP Connectivity test.\n");
        }
        t.append("Log line ").append(e.getNumeroLinha()).append(":\n\n");
        List<String> contexto = e.getContexto();
        for (int i = 0; i < contexto.size(); i++) {
            t.append(i == e.getIndiceLinha() ? ">> " : "   ").append(contexto.get(i)).append('\n');
        }
        areaContexto.setText(t.toString());
        areaContexto.setCaretPosition(0);
        abasDetalhe.setSelectedIndex(0);
    }

    private void atualizarContadores() {
        int[] n = new int[Severidade.values().length];
        for (int i = 0; i < modelo.getRowCount(); i++) {
            n[modelo.get(i).getSeveridade().ordinal()]++;
        }
        labelAlert.setText(" ALERT: " + n[Severidade.ALERT.ordinal()] + " ");
        labelWarning.setText(" WARNING: " + n[Severidade.WARNING.ordinal()] + " ");
        labelInfo.setText(" INFO: " + n[Severidade.INFO.ordinal()] + " ");
        pintar(labelAlert, Severidade.ALERT);
        pintar(labelWarning, Severidade.WARNING);
        pintar(labelInfo, Severidade.INFO);
    }

    private void limpar() {
        todosEventos.clear();
        jaRecebidos.clear();
        modelo.definir(new ArrayList<>());
        areaContexto.setText("Click an event to see the log lines around it.");
        areaResumo.setText("");
        labelVeredito.setText(" ");
        abasDetalhe.setSelectedIndex(0);
        atualizarContadores();
    }

    private boolean ocupado() {
        return monitor != null || analise != null;
    }

    private void atualizarBotoes() {
        boolean ocupado = ocupado();
        botaoIniciar.setEnabled(!ocupado);
        botaoParar.setEnabled(monitor != null);
        botaoAnalisar.setEnabled(!ocupado);
        botaoRestaurar.setEnabled(!ocupado);
        // Durante a captura o teste fica fixo; depois dá para trocar e ver o resumo de outro teste
        boxTeste.setEnabled(!ocupado);
    }

    private TesteFiltroLogs testeSelecionado() {
        return (TesteFiltroLogs) boxTeste.getSelectedItem();
    }

    // ------------------------------------------------------------------ apoio visual

    private static Color corDe(Severidade s) {
        switch (s) {
            case ALERT:
                return COR_ALERT;
            case WARNING:
                return COR_WARNING;
            default:
                return COR_INFO;
        }
    }

    private static Color textoSobre(Severidade s) {
        return s == Severidade.WARNING ? Color.BLACK : Color.WHITE;
    }

    private static void pintar(JLabel label, Severidade s) {
        label.setBackground(corDe(s));
        label.setForeground(textoSobre(s));
    }

    private static JLabel contador() {
        JLabel l = new JLabel();
        l.setOpaque(true);
        l.setFont(l.getFont().deriveFont(Font.BOLD));
        return l;
    }

    private static JTextArea areaTexto() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        return area;
    }

    private static class RendererSeveridade extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable tabela, Object valor, boolean selecionado,
                                                       boolean temFoco, int linha, int coluna) {
            super.getTableCellRendererComponent(tabela, valor, selecionado, temFoco, linha, coluna);
            setHorizontalAlignment(SwingConstants.CENTER);
            setFont(getFont().deriveFont(Font.BOLD));
            if (valor instanceof Severidade) {
                Severidade s = (Severidade) valor;
                setBackground(corDe(s));
                setForeground(textoSobre(s));
            }
            return this;
        }
    }

    // Tabela de eventos: um evento agrupado que muda de contador é atualizado na mesma linha
    private static class ModeloEventos extends AbstractTableModel {
        private static final String[] COLUNAS = {"Time", "Severity", "Category", "Rule", "Suggested action", "#"};
        private List<LogEvent> eventos = new ArrayList<>();
        private final Map<LogEvent, Integer> posicao = new IdentityHashMap<>();

        void definir(List<LogEvent> novos) {
            eventos = novos;
            posicao.clear();
            for (int i = 0; i < eventos.size(); i++) {
                posicao.put(eventos.get(i), i);
            }
            fireTableDataChanged();
        }

        void adicionar(LogEvent e) {
            posicao.put(e, eventos.size());
            eventos.add(e);
            fireTableRowsInserted(eventos.size() - 1, eventos.size() - 1);
        }

        void atualizar(LogEvent e) {
            Integer i = posicao.get(e);
            if (i != null) {
                fireTableRowsUpdated(i, i);
            }
        }

        LogEvent get(int linha) {
            return eventos.get(linha);
        }

        @Override
        public int getRowCount() {
            return eventos.size();
        }

        @Override
        public int getColumnCount() {
            return COLUNAS.length;
        }

        @Override
        public String getColumnName(int coluna) {
            return COLUNAS[coluna];
        }

        @Override
        public Object getValueAt(int linha, int coluna) {
            LogEvent e = eventos.get(linha);
            switch (coluna) {
                case 0:
                    return e.getHorario().isEmpty() ? "line " + e.getNumeroLinha() : e.getHorario();
                case 1:
                    return e.getSeveridade();
                case 2:
                    return TesteFiltroLogs.nomeCategoria(e.getCategoria());
                case 3:
                    return e.getIdRegra() + "  " + e.getNomeExibicao();
                case 4:
                    return e.isConsequenciaQueda() ? e.getAcao() + "  (after session drop)" : e.getAcao();
                default:
                    return e.getContador();
            }
        }
    }
}

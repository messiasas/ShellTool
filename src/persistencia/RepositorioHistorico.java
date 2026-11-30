package persistencia;

import avaliacao.ExecucaoAvaliada;
import avaliacao.RegistroTeste;
import avaliacao.ResumoFiltroLogs;
import avaliacao.TesteFiltroLogs;
import avaliacao.Veredito;
import model.LogEvent;
import model.Plataforma;
import model.ResultadoExecucao;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/*O RepositorioHistorico salva o relatório de um teste gravado em um arquivo .txt, na pasta ShellTool\historico\.*/

/*entra em ação quando você clica em Record test, roda os comandos e depois clica em Finish. Nesse momento, tudo o que ficou guardado
 no RegistroTeste (que você já viu em avaliacao) vira um arquivo de texto.*/
public class RepositorioHistorico {

    private static final DateTimeFormatter FORMATO_NOME = DateTimeFormatter.ofPattern("MM-dd-yy");
    private static final DateTimeFormatter FORMATO_DATA = DateTimeFormatter.ofPattern("MM/dd/yyyy");
    private static final DateTimeFormatter FORMATO_HORA = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Path pasta;

    public RepositorioHistorico() {
        pasta = PastaDados.obter().resolve("historico");
    }

    public static String limparNome(String nome) {
        return nome.replaceAll("[\\\\/:*?\"<>|]", "").trim();
    }

    public Path caminhoPara(String nomeLimpo, LocalDateTime inicio) {
        return pasta.resolve(nomeLimpo + "-" + inicio.format(FORMATO_NOME) + ".txt");
    }

    // evita escrever um mesmo teste com o mesmo nome de um ja existente. exemplo: Teste-11-19-26 (3).txt
    public Path proximoLivre(Path caminho) {
        String nome = caminho.getFileName().toString();
        String base = nome.substring(0, nome.length() - ".txt".length());
        int n = 2;
        Path candidato = caminho;
        while (Files.exists(candidato)) {
            candidato = caminho.resolveSibling(base + " (" + n + ").txt");
            n++;
        }
        return candidato;
    }

    /*cria a pasta historico se ainda nao existir.
    * pede o texto completo no relatorio ao montarConteudo()
    * converte as quebras de linha para padrao windows
    * grava o arquivo em UTF-8*/
    public void salvar(Path caminho, RegistroTeste registro, String nomeTeste, LocalDateTime fim)
            throws IOException {
        Files.createDirectories(pasta);
        String conteudo = montarConteudo(registro, nomeTeste, fim);
        conteudo = conteudo.replace("\n", "\r\n");
        Files.writeString(caminho, conteudo, StandardCharsets.UTF_8);
    }

    // screver texto, linha por linha
    private String montarConteudo(RegistroTeste registro, String nomeTeste, LocalDateTime fim) {
        StringBuilder t = new StringBuilder();
        t.append("=== Test record: ").append(nomeTeste).append(" ===\n");
        t.append("Date: ").append(registro.getInicio().format(FORMATO_DATA))
                .append("   Start: ").append(registro.getInicio().format(FORMATO_HORA))
                .append("   End: ").append(fim.format(FORMATO_HORA)).append('\n');
        boolean android = registro.getPlataforma() == Plataforma.ANDROID;
        t.append("Platform: ").append(registro.getPlataforma())
                .append(android ? " | Device: " : " | Address: ")
                .append(registro.getAlvo()).append('\n');
        t.append("PN: ").append(valorOuNaoIdentificado(registro.getPn())).append('\n');
        t.append("SN: ").append(valorOuNaoIdentificado(registro.getSn())).append('\n');
        t.append("Summary: ")
                .append(registro.contar(Veredito.OK)).append(" OK, ")
                .append(registro.contar(Veredito.ALERTA)).append(" WARNING, ")
                .append(registro.contar(Veredito.FALHA)).append(" FAIL, ")
                .append(registro.contar(Veredito.INFO)).append(" INFO\n");

        for (ExecucaoAvaliada e : registro.getExecucoes()) {
            ResultadoExecucao r = e.getResultado();
            Integer codigo = r.getCodigoSaida();

            t.append('\n');
            t.append("--- [").append(e.getHora().format(FORMATO_HORA)).append("] ")
                    .append(e.getNomeTeste()).append(" ---\n");
            t.append("Command: ").append(r.getTextoComando()).append('\n');
            t.append("Verdict: ").append(e.getAvaliacao().getVeredito())
                    .append(" - ").append(e.getAvaliacao().getDetalhe()).append('\n');
            t.append("Exit code: ").append(codigo == null ? "-" : codigo.toString())
                    .append(" | Duration: ").append(segundos(r.getDuracaoMs())).append(" s\n");
            t.append("Output:\n").append(r.getSaida());
            if (!r.getSaida().endsWith("\n")) {
                t.append('\n');
            }
        }
        return t.toString();
    }

    /* Filter Logs: grava a execução sem perguntar o nome (FilterLogs-<teste>-MM-dd-yy.txt, numerado se já existir).
    origem = "Prolin | Address: ip:porta" ou "File: caminho"; logBruto = arquivo guardado ou null (notaLogBruto explica). */
    public Path salvarFiltroLogs(ResumoFiltroLogs resumo, LocalDateTime inicio, LocalDateTime fim, String origem,
                                 String pn, String sn, String versaoRegras, Path logBruto, String notaLogBruto)
            throws IOException {
        Files.createDirectories(pasta);
        String nome = limparNome("FilterLogs-" + resumo.getTeste().toString().replace("&", "and").replace(' ', '_'));
        Path caminho = proximoLivre(caminhoPara(nome, inicio));

        StringBuilder t = new StringBuilder();
        t.append("=== Filter Logs: ").append(resumo.getTeste()).append(" ===\n");
        t.append("Date: ").append(inicio.format(FORMATO_DATA))
                .append("   Start: ").append(inicio.format(FORMATO_HORA))
                .append("   End: ").append(fim.format(FORMATO_HORA)).append('\n');
        t.append("Source: ").append(origem).append('\n');
        t.append("PN: ").append(valorOuNaoIdentificado(pn)).append('\n');
        t.append("SN: ").append(valorOuNaoIdentificado(sn)).append('\n');
        // Ainda não há comando conhecido no Prolin para a versão do firmware
        t.append("Firmware: ").append(RegistroTeste.NAO_IDENTIFICADO).append('\n');
        t.append("Rules version: ").append(versaoRegras == null || versaoRegras.isEmpty() ? "-" : versaoRegras)
                .append('\n');
        t.append("Verdict: ").append(resumo.getVeredito()).append('\n');
        t.append("Raw log: ").append(logBruto != null ? logBruto.toString() : notaLogBruto).append('\n');

        t.append("\n--- Summary ---\n").append(resumo.texto());

        t.append("\n--- Events (").append(resumo.getConsiderados().size()).append(") ---\n");
        for (LogEvent e : resumo.getConsiderados()) {
            t.append('[').append(e.getHorario().isEmpty() ? "line " + e.getNumeroLinha() : e.getHorario())
                    .append("] ").append(e.getSeveridade()).append("  ")
                    .append(TesteFiltroLogs.nomeCategoria(e.getCategoria())).append("  ")
                    .append(e.getIdRegra()).append(' ').append(e.getNomeExibicao());
            if (e.getContador() > 1) {
                t.append(" (x").append(e.getContador()).append(')');
            }
            t.append(" - ").append(e.getAcao()).append('\n');
            t.append("    ").append(e.getLinha()).append('\n');
        }

        Files.writeString(caminho, t.toString().replace("\n", "\r\n"), StandardCharsets.UTF_8);
        return caminho;
    }

    //se o PN ou o SN não foi lido, escreve not identified em vez de deixar em branco ou escrever null
    private static String valorOuNaoIdentificado(String valor) {
        return (valor == null || valor.isEmpty()) ? RegistroTeste.NAO_IDENTIFICADO : valor;
    }

    //segundos converte milissegundos em segundos com uma casa decimal
    public static String segundos(long ms) {
        return String.format(Locale.US, "%.1f", ms / 1000.0);
    }
}

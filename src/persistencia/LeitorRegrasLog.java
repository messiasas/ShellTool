package persistencia;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import model.ConjuntoRegrasLog;
import model.ConjuntoRegrasLog.EntradaTabela;
import model.ConjuntoRegrasLog.Ignorar;
import model.ConjuntoRegrasLog.Mascara;
import model.ConjuntoRegrasLog.Padrao;
import model.ConjuntoRegrasLog.RegraBase;
import model.ConjuntoRegrasLog.Sequencia;
import model.ConjuntoRegrasLog.Valor;
import model.Severidade;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/* Lê o JSON de regras do Filter Logs (Gson) e monta o ConjuntoRegrasLog.
Cada regra é validada sozinha: regex que não compila, campo obrigatório faltando ou severidade
desconhecida descartam SÓ aquela regra e geram uma mensagem em conjunto.problemas.
Só um JSON ilegível (erro de sintaxe) impede a leitura e gera IOException. */
public class LeitorRegrasLog {

    // Severidades aceitas dentro das tabelas (cme, reg_status...)
    private static final Set<String> SEVERIDADES_TABELA =
            Set.of("ALERT", "WARNING", "INFO", "IGNORE", "OK", "ALERT_IF_PERSISTENT");

    private static final Pattern PLACEHOLDER_TABELA = Pattern.compile("\\{([A-Za-z_]+):(\\d+)\\}");

    private final ConjuntoRegrasLog conjunto = new ConjuntoRegrasLog();

    private LeitorRegrasLog() {
    }

    public static ConjuntoRegrasLog ler(String texto) throws IOException {
        return new LeitorRegrasLog().lerTexto(texto);
    }

    // Lê a cópia da pasta de dados (criada a partir do padrão na primeira vez)
    public static ConjuntoRegrasLog lerArquivoDoUsuario() throws IOException {
        return ler(new RegrasFilterLogs().carregarTexto());
    }

    private ConjuntoRegrasLog lerTexto(String texto) throws IOException {
        JsonObject raiz;
        try {
            JsonElement e = JsonParser.parseString(removerComentarios(texto));
            if (!e.isJsonObject()) {
                throw new IOException("The rules file must contain a JSON object ({ ... }).");
            }
            raiz = e.getAsJsonObject();
        } catch (JsonParseException ex) {
            throw new IOException("The rules file is not valid JSON: " + ex.getMessage(), ex);
        }

        conjunto.versao = texto(raiz, "version", "");
        lerLimites(raiz);
        lerTabelas(raiz);
        lerMascaras(raiz);
        lerMarcadoresBoot(raiz);
        lerIgnorar(raiz);
        lerPadroes(raiz);
        lerValores(raiz);
        lerSequencias(raiz);
        return conjunto;
    }

    // Linhas iniciadas por # são comentários do técnico; viram linhas vazias para não mudar a numeração dos erros
    private static String removerComentarios(String texto) {
        StringBuilder sb = new StringBuilder();
        for (String linha : texto.split("\n", -1)) {
            if (!linha.trim().startsWith("#")) {
                sb.append(linha);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private void lerLimites(JsonObject raiz) {
        JsonObject t = objeto(raiz, "thresholds");
        if (t != null) {
            conjunto.tempoLimiteRegistroS = inteiro(t, "registration_timeout_s", conjunto.tempoLimiteRegistroS, "thresholds");
            conjunto.limiteCsqFraco = inteiro(t, "csq_weak_threshold", conjunto.limiteCsqFraco, "thresholds");
            conjunto.carenciaIpAposQuedaS = inteiro(t, "ip_after_drop_grace_s", conjunto.carenciaIpAposQuedaS, "thresholds");
            conjunto.ciclosRecuperacaoFalha = inteiro(t, "recovery_cycles_fail", conjunto.ciclosRecuperacaoFalha, "thresholds");
            conjunto.janelaRecuperacaoS = inteiro(t, "recovery_window_s", conjunto.janelaRecuperacaoS, "thresholds");
        }
        JsonObject c = objeto(raiz, "default_context");
        if (c != null) {
            conjunto.contextoAntes = inteiro(c, "before", conjunto.contextoAntes, "default_context");
            conjunto.contextoDepois = inteiro(c, "after", conjunto.contextoDepois, "default_context");
        }
    }

    private void lerTabelas(JsonObject raiz) {
        JsonObject tabelas = objeto(raiz, "tables");
        if (tabelas == null) {
            return;
        }
        for (Map.Entry<String, JsonElement> tabela : tabelas.entrySet()) {
            if (!tabela.getValue().isJsonObject()) {
                problema("Table \"" + tabela.getKey() + "\" must be a JSON object. Table discarded.");
                continue;
            }
            Map<String, EntradaTabela> entradas = new HashMap<>();
            for (Map.Entry<String, JsonElement> e : tabela.getValue().getAsJsonObject().entrySet()) {
                String onde = "Table \"" + tabela.getKey() + "\", code \"" + e.getKey() + "\"";
                JsonElement v = e.getValue();
                if (v.isJsonObject()) {
                    JsonObject o = v.getAsJsonObject();
                    String sev = texto(o, "severity", null);
                    if (sev != null && !SEVERIDADES_TABELA.contains(sev.trim().toUpperCase())) {
                        problema(onde + ": unknown severity \"" + sev + "\" (use ALERT, WARNING, INFO, IGNORE, OK"
                                + " or ALERT_IF_PERSISTENT). Entry discarded.");
                        continue;
                    }
                    entradas.put(e.getKey(), new EntradaTabela(texto(o, "text", ""),
                            sev == null ? null : sev.trim().toUpperCase()));
                } else if (v.isJsonPrimitive()) {
                    entradas.put(e.getKey(), new EntradaTabela(v.getAsString(), null));
                } else {
                    problema(onde + ": unsupported value. Entry discarded.");
                }
            }
            conjunto.tabelas.put(tabela.getKey(), entradas);
        }
    }

    private void lerMascaras(JsonObject raiz) {
        int i = 0;
        for (JsonObject o : itens(raiz, "mask")) {
            i++;
            String nome = texto(o, "name", "mask #" + i);
            String onde = "Mask \"" + nome + "\"";
            Pattern p = regexObrigatoria(o, "pattern", onde);
            String substituto = texto(o, "replace", null);
            if (p == null) {
                continue;
            }
            if (substituto == null) {
                problema(onde + ": missing required field \"replace\". Mask discarded.");
                continue;
            }
            conjunto.mascaras.add(new Mascara(nome, p, Matcher.quoteReplacement(substituto)));
        }
    }

    private void lerMarcadoresBoot(JsonObject raiz) {
        int i = 0;
        for (JsonObject o : itens(raiz, "boot_markers")) {
            i++;
            Pattern p = regexObrigatoria(o, "pattern", "Boot marker #" + i);
            if (p != null) {
                conjunto.marcadoresBoot.add(p);
            }
        }
    }

    private void lerIgnorar(JsonObject raiz) {
        for (JsonObject o : itens(raiz, "ignore")) {
            String id = texto(o, "id", null);
            String onde = rotulo(id, "ignore");
            if (id == null) {
                problema(onde + ": missing required field \"id\". Rule discarded.");
                continue;
            }
            Pattern p = regexObrigatoria(o, "pattern", onde);
            if (p != null) {
                conjunto.ignorar.add(new Ignorar(id, p));
            }
        }
    }

    private void lerPadroes(JsonObject raiz) {
        for (JsonObject o : itens(raiz, "patterns")) {
            Padrao r = new Padrao();
            String onde = rotulo(texto(o, "id", null), "patterns");
            if (!lerBase(o, r, onde)) {
                continue;
            }
            r.padrao = regexObrigatoria(o, "pattern", onde);
            if (r.padrao == null) {
                continue;
            }
            r.acao = texto(o, "action", null);
            if (r.acao == null) {
                problema(onde + ": missing required field \"action\". Rule discarded.");
                continue;
            }

            String sev = texto(o, "severity", null);
            String porCodigo = texto(o, "severity_by_code", null);
            if (sev == null && porCodigo == null) {
                problema(onde + ": missing required field \"severity\" (or \"severity_by_code\"). Rule discarded.");
                continue;
            }
            if (sev != null) {
                r.severidade = Severidade.deTexto(sev);
                if (r.severidade == null) {
                    problema(onde + ": unknown severity \"" + sev + "\" (use ALERT, WARNING or INFO). Rule discarded.");
                    continue;
                }
            } else {
                if (!conjunto.tabelas.containsKey(porCodigo)) {
                    problema(onde + ": \"severity_by_code\" refers to table \"" + porCodigo
                            + "\", which does not exist in \"tables\". Rule discarded.");
                    continue;
                }
                r.tabelaSeveridade = porCodigo;
            }
            if (!tabelasDaAcaoExistem(r.acao, onde)) {
                continue;
            }

            JsonObject ctx = objeto(o, "context");
            if (ctx != null) {
                if (ctx.has("before")) {
                    r.contextoAntes = inteiro(ctx, "before", conjunto.contextoAntes, onde);
                }
                if (ctx.has("after")) {
                    r.contextoDepois = inteiro(ctx, "after", conjunto.contextoDepois, onde);
                }
            }
            r.agruparSegundos = inteiro(o, "group_seconds", 0, onde);
            r.contaRecuperacao = booleano(o, "counts_as_recovery", false);
            conjunto.padroes.add(r);
        }
    }

    private void lerValores(JsonObject raiz) {
        for (JsonObject o : itens(raiz, "values")) {
            Valor r = new Valor();
            String onde = rotulo(texto(o, "id", null), "values");
            if (!lerBase(o, r, onde)) {
                continue;
            }
            r.padrao = regexObrigatoria(o, "pattern", onde);
            if (r.padrao == null) {
                continue;
            }
            JsonArray semSinal = o.has("no_signal") && o.get("no_signal").isJsonArray()
                    ? o.getAsJsonArray("no_signal") : null;
            if (semSinal != null) {
                Set<Integer> valores = new HashSet<>();
                for (JsonElement e : semSinal) {
                    try {
                        valores.add(e.getAsInt());
                    } catch (RuntimeException ex) {
                        problema(onde + ": \"no_signal\" must contain only numbers; value " + e + " ignored.");
                    }
                }
                r.semSinal = valores;
            }
            conjunto.valores.add(r);
        }
    }

    private void lerSequencias(JsonObject raiz) {
        for (JsonObject o : itens(raiz, "sequences")) {
            Sequencia r = new Sequencia();
            String onde = rotulo(texto(o, "id", null), "sequences");
            if (!lerBase(o, r, onde)) {
                continue;
            }
            r.inicio = regexObrigatoria(o, "start", onde);
            if (r.inicio == null) {
                continue;
            }
            if (o.has("reset")) {
                r.reinicio = regexObrigatoria(o, "reset", onde);
                if (r.reinicio == null) {
                    continue;
                }
            }
            r.janelaS = inteiro(o, "window_s", 0, onde);
            r.janelaLinhas = inteiro(o, "window_lines", 0, onde);
            if (r.janelaS <= 0 && r.janelaLinhas <= 0) {
                problema(onde + ": missing required field \"window_s\" or \"window_lines\". Rule discarded.");
                continue;
            }
            r.minimo = inteiro(o, "min", 0, onde);
            if (r.minimo <= 0) {
                problema(onde + ": missing required field \"min\" (must be 1 or more). Rule discarded.");
                continue;
            }
            String sev = texto(o, "severity", null);
            r.severidade = Severidade.deTexto(sev);
            if (sev == null) {
                problema(onde + ": missing required field \"severity\". Rule discarded.");
                continue;
            }
            if (r.severidade == null) {
                problema(onde + ": unknown severity \"" + sev + "\" (use ALERT, WARNING or INFO). Rule discarded.");
                continue;
            }
            r.acao = texto(o, "action", null);
            if (r.acao == null) {
                problema(onde + ": missing required field \"action\". Rule discarded.");
                continue;
            }
            conjunto.sequencias.add(r);
        }
    }

    // id, category e name são obrigatórios em padrões, valores e sequências
    private boolean lerBase(JsonObject o, RegraBase r, String onde) {
        r.id = texto(o, "id", null);
        r.categoria = texto(o, "category", null);
        r.nome = texto(o, "name", null);
        for (String[] campo : new String[][]{{"id", r.id}, {"category", r.categoria}, {"name", r.nome}}) {
            if (campo[1] == null || campo[1].isBlank()) {
                problema(onde + ": missing required field \"" + campo[0] + "\". Rule discarded.");
                return false;
            }
        }
        r.confirmada = booleano(o, "confirmed", true);
        return true;
    }

    // {tabela:N} na ação precisa apontar para uma tabela existente
    private boolean tabelasDaAcaoExistem(String acao, String onde) {
        Matcher m = PLACEHOLDER_TABELA.matcher(acao);
        while (m.find()) {
            if (!conjunto.tabelas.containsKey(m.group(1))) {
                problema(onde + ": \"action\" uses {" + m.group(1) + ":" + m.group(2)
                        + "}, but table \"" + m.group(1) + "\" does not exist. Rule discarded.");
                return false;
            }
        }
        return true;
    }

    private Pattern regexObrigatoria(JsonObject o, String campo, String onde) {
        String texto = texto(o, campo, null);
        if (texto == null || texto.isEmpty()) {
            problema(onde + ": missing required field \"" + campo + "\". Rule discarded.");
            return null;
        }
        try {
            return Pattern.compile(texto);
        } catch (PatternSyntaxException ex) {
            problema(onde + ": invalid regex in \"" + campo + "\": " + ex.getDescription()
                    + " (near index " + ex.getIndex() + "). Rule discarded.");
            return null;
        }
    }

    private static String rotulo(String id, String secao) {
        return id == null ? "Rule without id in \"" + secao + "\"" : "Rule " + id;
    }

    private void problema(String mensagem) {
        conjunto.problemas.add(mensagem);
    }

    private Iterable<JsonObject> itens(JsonObject raiz, String secao) {
        java.util.List<JsonObject> lista = new java.util.ArrayList<>();
        if (!raiz.has(secao)) {
            return lista;
        }
        if (!raiz.get(secao).isJsonArray()) {
            problema("Section \"" + secao + "\" must be a JSON array ([ ... ]). Section ignored.");
            return lista;
        }
        int i = 0;
        for (JsonElement e : raiz.getAsJsonArray(secao)) {
            i++;
            if (e.isJsonObject()) {
                lista.add(e.getAsJsonObject());
            } else {
                problema("Section \"" + secao + "\", item #" + i + " is not a JSON object. Item ignored.");
            }
        }
        return lista;
    }

    private static JsonObject objeto(JsonObject o, String campo) {
        return (o.has(campo) && o.get(campo).isJsonObject()) ? o.getAsJsonObject(campo) : null;
    }

    private static String texto(JsonObject o, String campo, String padrao) {
        if (!o.has(campo) || o.get(campo).isJsonNull() || !o.get(campo).isJsonPrimitive()) {
            return padrao;
        }
        return o.get(campo).getAsString();
    }

    private int inteiro(JsonObject o, String campo, int padrao, String onde) {
        if (!o.has(campo) || o.get(campo).isJsonNull()) {
            return padrao;
        }
        try {
            return o.get(campo).getAsInt();
        } catch (RuntimeException ex) {
            problema(onde + ": \"" + campo + "\" must be a whole number; using " + padrao + ".");
            return padrao;
        }
    }

    private static boolean booleano(JsonObject o, String campo, boolean padrao) {
        if (!o.has(campo) || !o.get(campo).isJsonPrimitive()) {
            return padrao;
        }
        return o.get(campo).getAsBoolean();
    }
}

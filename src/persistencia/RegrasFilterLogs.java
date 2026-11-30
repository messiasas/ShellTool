package persistencia;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/* Regras do caderno Filter Logs.
O padrão vem embutido no JAR (/recursos/filter_logs/default_rules.json). Na primeira execução
ele é copiado para a pasta de dados como filter_logs_rules.json; daí em diante o motor lê sempre
essa cópia, para que o técnico possa editar as regras sem recompilar. */
public class RegrasFilterLogs {

    private static final String RECURSO_PADRAO = "/recursos/filter_logs/default_rules.json";
    private static final String NOME_ARQUIVO = "filter_logs_rules.json";

    private final Path arquivo;

    public RegrasFilterLogs() {
        arquivo = PastaDados.obter().resolve(NOME_ARQUIVO);
    }

    public Path getArquivo() {
        return arquivo;
    }

    // Garante que a cópia existe na pasta de dados e devolve o caminho dela.
    // Se o arquivo já existe (talvez editado pelo usuário), não é tocado.
    public Path garantirArquivo() throws IOException {
        if (!Files.exists(arquivo)) {
            Files.createDirectories(arquivo.getParent());
            try (InputStream padrao = abrirPadrao()) {
                Files.copy(padrao, arquivo);
            }
        }
        return arquivo;
    }

    // Texto JSON das regras em uso (a cópia da pasta de dados)
    public String carregarTexto() throws IOException {
        String texto = Files.readString(garantirArquivo(), StandardCharsets.UTF_8);
        return texto.startsWith("﻿") ? texto.substring(1) : texto;
    }

    // "Restore default rules": sobrescreve a cópia da pasta de dados com o padrão do JAR
    public void restaurarPadrao() throws IOException {
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, textoPadrao(), StandardCharsets.UTF_8);
    }

    // Texto JSON das regras padrão embutidas no JAR (útil para "restaurar padrão")
    public static String textoPadrao() throws IOException {
        try (InputStream padrao = abrirPadrao()) {
            return new String(padrao.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static InputStream abrirPadrao() throws IOException {
        InputStream in = RegrasFilterLogs.class.getResourceAsStream(RECURSO_PADRAO);
        if (in == null) {
            throw new IOException("Default rules resource not found in the JAR: " + RECURSO_PADRAO);
        }
        return in;
    }
}

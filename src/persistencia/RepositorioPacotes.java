package persistencia;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import model.PacoteTerminal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/* Guarda os pacotes criados na aba Prepare Terminals em ShellTool\pacotes.json. */
public class RepositorioPacotes {

    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Path arquivo;

    public RepositorioPacotes() {
        arquivo = PastaDados.obter().resolve("pacotes.json");
    }

    public Path getArquivo() {
        return arquivo;
    }

    // Arquivo ausente = nenhum pacote ainda
    public List<PacoteTerminal> carregar() throws IOException {
        if (!Files.exists(arquivo)) {
            return new ArrayList<>();
        }
        String texto = Files.readString(arquivo, StandardCharsets.UTF_8);
        if (texto.startsWith("﻿")) {
            texto = texto.substring(1);
        }
        try {
            List<PacoteTerminal> lista = gson.fromJson(texto, new TypeToken<List<PacoteTerminal>>() { }.getType());
            return lista == null ? new ArrayList<>() : new ArrayList<>(lista);
        } catch (JsonParseException e) {
            throw new IOException("Invalid JSON in " + arquivo + ": " + e.getMessage(), e);
        }
    }

    public void salvar(List<PacoteTerminal> pacotes) throws IOException {
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, gson.toJson(pacotes), StandardCharsets.UTF_8);
    }
}

package conexao;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/* Junta os BYTES que chegam em pedaços e só monta a linha quando encontra o fim dela (\n, \r ou \r\n).
Só então decodifica: UTF-8 e, se os bytes não forem UTF-8 válido, Latin-1 (logs antigos/acentos de outra codificação).
Assim um caractere acentuado que chegou dividido entre duas leituras não é cortado. */
public class LeitorLinhas {

    // Linha sem fim (lixo binário, por exemplo): entrega mesmo assim para não crescer sem limite
    private static final int TAMANHO_MAXIMO = 64 * 1024;

    private final ByteArrayOutputStream atual = new ByteArrayOutputStream();
    // \r no fim do pedaço anterior: um \n logo em seguida é o mesmo fim de linha (\r\n)
    private boolean ultimoFoiCr = false;

    public List<String> receber(byte[] dados) {
        return receber(dados, dados.length);
    }

    public List<String> receber(byte[] dados, int tamanho) {
        List<String> linhas = new ArrayList<>();
        for (int i = 0; i < tamanho; i++) {
            byte b = dados[i];
            if (b == 0) {
                // NUL vem do "\r\0" do protocolo Telnet
                continue;
            }
            if (b == '\n') {
                if (!ultimoFoiCr) {
                    linhas.add(fecharLinha());
                }
                ultimoFoiCr = false;
            } else if (b == '\r') {
                linhas.add(fecharLinha());
                ultimoFoiCr = true;
            } else {
                ultimoFoiCr = false;
                atual.write(b);
                if (atual.size() >= TAMANHO_MAXIMO) {
                    linhas.add(fecharLinha());
                }
            }
        }
        return linhas;
    }

    // Texto do pedaço ainda sem fim de linha (ex.: o "login:" do telnetd)
    public String pendente() {
        return decodificar(atual.toByteArray());
    }

    // Fim da leitura: o que sobrou vira a última linha (null se não sobrou nada)
    public String esvaziar() {
        ultimoFoiCr = false;
        return atual.size() == 0 ? null : fecharLinha();
    }

    private String fecharLinha() {
        String linha = decodificar(atual.toByteArray());
        atual.reset();
        return linha;
    }

    public static String decodificar(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }
}

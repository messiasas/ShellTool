package conexao;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/*abre uma conexão Telnet com o terminal, envia comandos e recebe as respostas em texto limpo.*/
public class ConexaoTelnet {

    /*usa esses controles para saber o que nao é lixo e o que é de fato a mensagem,
    ou seja, são códigos de controle do protocolo Telnet*/
    private static final int IAC  = 255;
    private static final int DONT = 254;
    private static final int WILL = 251;
    private static final int SB   = 250;
    private static final int SE   = 240;

    private static final int ESC = 27;
    private static final byte CTRL_C = 0x03;

    private Socket socket;
    private InputStream entrada;
    private OutputStream saida;

    /*
    * Abre uma conexao com o terminal com timeout de 05 segundos, depois inicia uma thread em segundo plano
    * que fica lendo tudo que chega. Recebe funcoes aoReceber(chamada sempre que chega texto, por exemplo para mostrar na tela) e
    * aoDesconectar (chamada quando a conexão cai)
    * */
    public void conectar(String host, int porta,
                         Consumer<String> aoReceber,
                         Runnable aoDesconectar) throws IOException {
        // Texto já decodificado e sem \r, como sempre foi para os cadernos de comandos
        conectarBytes(host, porta, bytes -> {
            ByteArrayOutputStream texto = new ByteArrayOutputStream();
            for (byte b : bytes) {
                if (b != '\r') {
                    texto.write(b);
                }
            }
            if (texto.size() > 0) {
                aoReceber.accept(texto.toString(StandardCharsets.UTF_8));
            }
        }, aoDesconectar);
    }

    /* Igual ao conectar(), mas entrega os BYTES já sem os códigos Telnet/ESC, mantendo \r.
    Quem recebe decide onde termina cada linha e só então decodifica (ex.: o monitor do Filter Logs),
    sem cortar um caractere UTF-8 que chegou dividido entre duas leituras. */
    public void conectarBytes(String host, int porta,
                              Consumer<byte[]> aoReceber,
                              Runnable aoDesconectar) throws IOException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, porta), 5000);
        entrada = socket.getInputStream();
        saida = socket.getOutputStream();

        Thread leitor = new Thread(() -> lerContinuamente(aoReceber, aoDesconectar));
        leitor.setDaemon(true);
        leitor.start();
    }

    /* Envia um comando de texto, com Enter no final (\r\n). */
    public void enviar(String comando) throws IOException {
        saida.write((comando + "\r\n").getBytes(StandardCharsets.UTF_8));
        saida.flush();
    }

    /*Envia bytes "crus", sem acrescentar nada. Serve para teclas especiais, como Ctrl+C*/
    public void enviarBytes(byte[] bytes) throws IOException {
        saida.write(bytes);
        saida.flush();
    }

    /* Ctrl+C (byte 0x03): o terminal interrompe o comando que está rodando no shell.
    Usado no Cancel, no tempo esgotado dos comandos e no Stop do Filter Logs. */
    public void enviarCtrlC() throws IOException {
        enviarBytes(new byte[]{CTRL_C});
    }

    /* Fica lendo o que chega do terminal e filtra o lixo
    * O que sobra, só os bytes do texto legível (com \r), vai para aoReceber. Quando a conexão termina, chama aoDesconectar
    * */
    private void lerContinuamente(Consumer<byte[]> aoReceber, Runnable aoDesconectar) {
        byte[] buffer = new byte[1024];
        // 0 = texto, 1 = após IAC, 2 = opção, 3 = dentro de SB, 4 = IAC em SB, 5 = após ESC, 6 = dentro de ESC[
        int estado = 0;
        try {
            int lidos;
            while ((lidos = entrada.read(buffer)) != -1) {
                ByteArrayOutputStream texto = new ByteArrayOutputStream();

                for (int i = 0; i < lidos; i++) {
                    int b = buffer[i] & 0xFF;

                    switch (estado) {
                        case 0:
                            if (b == IAC) {
                                estado = 1;
                            } else if (b == ESC) {
                                estado = 5;
                            } else {
                                texto.write(b);
                            }
                            break;
                        case 1:
                            if (b == IAC) {
                                texto.write(b);
                                estado = 0;
                            } else if (b >= WILL && b <= DONT) {
                                estado = 2;
                            } else if (b == SB) {
                                estado = 3;
                            } else {
                                estado = 0;
                            }
                            break;
                        case 2:
                            estado = 0;
                            break;
                        case 3:
                            if (b == IAC) {
                                estado = 4;
                            }
                            break;
                        case 4:
                            estado = (b == SE) ? 0 : 3;
                            break;
                        case 5:
                            estado = (b == '[') ? 6 : 0;
                            break;
                        case 6:
                            if (b >= 0x40 && b <= 0x7E) {
                                estado = 0;
                            }
                            break;
                    }
                }

                if (texto.size() > 0) {
                    aoReceber.accept(texto.toByteArray());
                }
            }
        } catch (IOException e) {
        }
        aoDesconectar.run();
    }

    public void desconectar() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException e) {
        }
        socket = null;
    }

    public boolean estaConectado() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }
}

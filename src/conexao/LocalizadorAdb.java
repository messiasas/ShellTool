package conexao;

import java.io.File;

/*Ele procura o adb.exe em três lugares, nesta ordem: o caminho do config.txt,
a pasta do SDK do Android Studio e, por último, "adb" no PATH.
 */
public class LocalizadorAdb {

    public static String resolver(String configurado) {
        // 1. Caminho escolhido pelo usuário (config.txt)
        if (new File(configurado).isFile()) {
            return configurado;
        }

        // 2. Android Studio (pasta padrão do SDK)
        File sdk = new File(System.getenv("LOCALAPPDATA"), "Android\\Sdk\\platform-tools\\adb.exe");
        if (sdk.isFile()) {
            return sdk.getAbsolutePath();
        }

        return "adb";
    }
}
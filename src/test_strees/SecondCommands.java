package test_strees;

/*O papel na aplicação: quando o ShellTool envia um Comando ao terminal,
o que volta é um ResultadoExecucao*/

import model.ResultadoExecucao;
import model.StatusExecucao;

import java.sql.SQLOutput;

public class SecondCommands {

    public static void main(String[] args){

        ResultadoExecucao r1 = new ResultadoExecucao("AT+CQS", "+CSQ: 21,99\nOK", 0, 120, StatusExecucao.CONCLUIDO);
        System.out.println("Comando "+ r1.getTextoComando() +", saida "+ r1.getSaida() +", Status "+ r1.getStatus());

        System.out.println("RESULT: "+r1.toString());

    }
}

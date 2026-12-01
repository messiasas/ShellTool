package test_strees;

import model.Comando;
import model.Plataforma;
import model.StatusExecucao;
import model.TipoComando;

import static model.TipoComando.SHELL;

public class FirstCommands {

    public static void main(String[] args){

        /*System.out.println("==== Buscando valores dos enuns ===");

        System.out.println("Classe Plataforma");
        for(Plataforma p : Plataforma.values()){
            System.out.println(p.name() +" -> "+ p);
        }

        System.out.println("");

        System.out.println("Classe StatusExecução");
        for(StatusExecucao st : StatusExecucao.values()){
            System.out.println(st.name()+" -> "+st);
        }

        System.out.println("");

        System.out.println("Classe TipoComando");
        for(TipoComando t: TipoComando.values()){
            System.out.println(t.name()+" -> "+ t);
        }*/

        System.out.println("");
        Comando c = new Comando("Teste01", Plataforma.ANDROID, "AT+CSQ","Signal level");

        System.out.println("nome: "+c.getNome());
        System.out.println("plataforma: "+c.getPlataforma());
        System.out.println("txtComando: "+c.getTxtComando());

        System.out.println("descricao: "+c.getDescricao());
        c.setCaderno("Caderno Teste");
        System.out.println("02 caderno: "+c.getCaderno());

        System.out.println("tipo: "+c.getTipo());
        System.out.println("Espera: "+c.getEsperaSegundos());
        c.setEsperaSegundos(5);
        System.out.println("02 Espera: "+c.getEsperaSegundos());

    }


}

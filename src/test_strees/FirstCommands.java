package test_strees;

import model.Comando;
import model.Plataforma;
import model.StatusExecucao;
import model.TipoComando;

import java.util.ArrayList;
import java.util.List;

import static model.TipoComando.SHELL;

public class FirstCommands {

    public static void main(String[] args){

        // Classes enum: Plataforma, StatusExecucao e TipoComando
        System.out.println("==== Buscando valores dos enuns ===");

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
        }

        // Classe: Comando
        System.out.println("=== Criação de comando ===");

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

        System.out.println("");

        //Classe: Comando
        System.out.println("=== Proteção dos Setters ===");
        c.setCaderno(null);
        System.out.println("setCaderno(null) -> "+c.getCaderno());
        c.setCaderno("     ");
        System.out.println("setCaderno(\"  \") -> "+c.getCaderno());
        c.setCaderno("  Caderno05  ");
        System.out.println("setCaderno(\"  Caderno05  \") -> "+c.getCaderno());

        System.out.println("");

        //Classe: Comando
        System.out.println("=== Criando cadernos ===");
        List<Comando> comando_list = new ArrayList<>();
        comando_list.add(new Comando("Caderno01", Plataforma.PROLIN, "at+cfun", "descricao01"));
        comando_list.add(new Comando("Caderno02", Plataforma.ANDROID, "at+CAT", "descricao02"));
        comando_list.add(new Comando("Caderno03", Plataforma.PROLIN, "at+cLAN", "descricao03"));
        comando_list.add(new Comando("Caderno04", Plataforma.ANDROID, "at+CAS", "descricao04"));
        comando_list.add(new Comando("Caderno05", Plataforma.ANDROID, "at+CERS", "descricao05"));
        comando_list.add(new Comando("Caderno06", Plataforma.PROLIN, "at+ORMS", "descricao06"));

        Comando wifi = new Comando("Interfaces", Plataforma.PROLIN, "ifconfig", "Network interfaces");
        wifi.setCaderno("Caderno WIFI");
        comando_list.add(wifi);

        Comando lan = new Comando("LAN Test", Plataforma.ANDROID, "namos +nacat", "descricao07");
        lan.setCaderno("Lan Caderno");
        comando_list.add(lan);

        System.out.println("[Telecom]");
        for(Comando t: comando_list){
            if(t.getCaderno().equals("Telecom")){
                System.out.println(t.getNome()+" - "+c.getDescricao());
            }
        }

        System.out.println("");

        System.out.println("[Outros cadernos]");
        for(Comando t: comando_list){
            if(!t.getCaderno().equals("Telecom")){
                System.out.println(t.getNome()+" - "+t.getDescricao());
            }
        }



    }


}

















package TelaPrincipal;

import conexao.PreparoTerminalSunmi.Estado;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;

/* Sinalzinho de cada etapa do Prepare Terminals: círculo cinza (pendente), azul (em andamento),
verde com check (concluída), laranja com ! (aviso) e vermelho com X (falha). */
public class IconeEtapa implements Icon {

    private static final int TAMANHO = 16;

    private final Estado estado;

    public IconeEtapa(Estado estado) {
        this.estado = estado;
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.translate(x, y);
        int d = TAMANHO - 2;
        switch (estado) {
            case PENDENTE -> {
                g2.setColor(new Color(170, 170, 170));
                g2.setStroke(new BasicStroke(1.5f));
                g2.drawOval(1, 1, d - 1, d - 1);
            }
            case ANDAMENTO -> {
                g2.setColor(new Color(25, 118, 210));
                g2.fillOval(1, 1, d, d);
                g2.setColor(Color.WHITE);
                g2.fillOval(5, 5, d - 8, d - 8);
            }
            case CONCLUIDA -> {
                g2.setColor(new Color(46, 125, 50));
                g2.fillOval(1, 1, d, d);
                g2.setColor(Color.WHITE);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                Path2D check = new Path2D.Float();
                check.moveTo(4.5, 8.5);
                check.lineTo(7, 11);
                check.lineTo(11.5, 5.5);
                g2.draw(check);
            }
            case AVISO -> {
                g2.setColor(new Color(239, 108, 0));
                g2.fillOval(1, 1, d, d);
                g2.setColor(Color.WHITE);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.drawLine(8, 4, 8, 8);
                g2.fillOval(7, 10, 2, 2);
            }
            case FALHA -> {
                g2.setColor(new Color(198, 40, 40));
                g2.fillOval(1, 1, d, d);
                g2.setColor(Color.WHITE);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.drawLine(5, 5, 11, 11);
                g2.drawLine(11, 5, 5, 11);
            }
        }
        g2.dispose();
    }

    @Override
    public int getIconWidth() {
        return TAMANHO;
    }

    @Override
    public int getIconHeight() {
        return TAMANHO;
    }
}

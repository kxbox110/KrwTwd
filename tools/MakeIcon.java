import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class MakeIcon {
    public static void main(String[] a) throws Exception {
        String out = a[0];
        int[][] sizes = {{48, 0}, {72, 0}, {96, 0}, {144, 0}, {192, 0}};
        String[] dirs = {"mipmap-mdpi", "mipmap-hdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"};
        for (int i = 0; i < sizes.length; i++) {
            int s = sizes[i][0];
            BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(0x2563EB), s, s, new Color(0x0F766E)));
            g.fill(new RoundRectangle2D.Float(0, 0, s, s, s * 0.22f, s * 0.22f));
            g.setColor(Color.WHITE);
            // 韓元符號: 字型可能沒有 ₩ 字元，所以用 "W" + 兩條橫線自己畫
            g.setFont(new Font("Dialog", Font.BOLD, (int) (s * 0.40)));
            drawCentered(g, "W", s, (int) (s * 0.42));
            g.setStroke(new BasicStroke(s * 0.03f));
            g.drawLine((int) (s * 0.30), (int) (s * 0.25), (int) (s * 0.70), (int) (s * 0.25));
            g.drawLine((int) (s * 0.30), (int) (s * 0.33), (int) (s * 0.70), (int) (s * 0.33));
            g.setFont(new Font("Dialog", Font.BOLD, (int) (s * 0.30)));
            drawCentered(g, "NT$", s, (int) (s * 0.82));
            g.setStroke(new BasicStroke(s * 0.025f));
            g.drawLine((int) (s * 0.2), (int) (s * 0.52), (int) (s * 0.8), (int) (s * 0.52));
            g.dispose();
            File d = new File(out, dirs[i]);
            d.mkdirs();
            ImageIO.write(img, "png", new File(d, "ic_launcher.png"));
        }
    }

    static void drawCentered(Graphics2D g, String t, int w, int baseline) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(t, (w - fm.stringWidth(t)) / 2, baseline);
    }
}

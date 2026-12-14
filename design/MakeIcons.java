import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.io.File;

class MakeIcons {
    static BufferedImage crop(BufferedImage source) {
        int w = source.getWidth(), h = source.getHeight();
        int left = w, top = h, right = -1, bottom = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int p = source.getRGB(x, y);
            int max = Math.max((p >> 16) & 255, Math.max((p >> 8) & 255, p & 255));
            if (max > 235) continue;
            left = Math.min(left, x); top = Math.min(top, y);
            right = Math.max(right, x); bottom = Math.max(bottom, y);
        }
        if (right < left || bottom < top) throw new IllegalStateException("Empty icon");
        int artWidth = right - left + 1, artHeight = bottom - top + 1;
        int side = Math.max(artWidth, artHeight);
        int pad = Math.round(side * .08f), total = side + 2 * pad;
        BufferedImage square = new BufferedImage(total, total, BufferedImage.TYPE_INT_ARGB);
        var g = square.createGraphics();
        g.setColor(java.awt.Color.WHITE); g.fillRect(0, 0, total, total);
        g.drawImage(source.getSubimage(left, top, artWidth, artHeight), pad + (side - artWidth) / 2, pad + (side - artHeight) / 2, null);
        g.dispose();
        return square;
    }

    static Path2D shape(int size, boolean round) {
        if (round) return new Path2D.Double(new Ellipse2D.Double(0, 0, size, size), null);
        Path2D shape = new Path2D.Double();
        double r = size * .215;
        shape.moveTo(r, 0); shape.lineTo(size - r, 0); shape.quadTo(size, 0, size, r);
        shape.lineTo(size, size - r); shape.quadTo(size, size, size - r, size);
        shape.lineTo(r, size); shape.quadTo(0, size, 0, size - r);
        shape.lineTo(0, r); shape.quadTo(0, 0, r, 0); shape.closePath();
        return shape;
    }

    static BufferedImage render(BufferedImage art, int size, int round, boolean foreground) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        if (!foreground) {
            Path2D shape = shape(size, round == 1);
            g.setColor(new java.awt.Color(247, 249, 252));
            g.fill(shape);
            g.setClip(shape);
            g.drawImage(art, 0, 0, size, size, null);
        } else {
            int inset = size / 5;
            g.drawImage(art, inset, inset, size - 2 * inset, size - 2 * inset, null);
        }
        g.dispose();
        return out;
    }

    static void write(BufferedImage image, File file) throws Exception {
        file.getParentFile().mkdirs();
        ImageIO.write(image, "png", file);
        System.out.println(file.getPath() + " " + image.getWidth() + "x" + image.getHeight() + " " + file.length());
    }

    public static void main(String[] args) throws Exception {
        BufferedImage source = ImageIO.read(new File(args[0]));
        if (source == null || source.getWidth() < 256) throw new IllegalArgumentException("Invalid icon source");
        File out = new File(args[1]);
        BufferedImage art = crop(source);
        write(art, new File(out, "source.png"));
        String[] densities = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
        int[] legacy = {48, 72, 96, 144, 192};
        for (int i = 0; i < densities.length; i++) {
            write(render(art, legacy[i], 0, false), new File(out, "mipmap-" + densities[i] + "/ic_launcher.png"));
            write(render(art, legacy[i], 1, false), new File(out, "mipmap-" + densities[i] + "/ic_launcher_round.png"));
        }
        write(render(art, 432, -1, true), new File(out, "drawable-nodpi/ic_launcher_foreground.png"));
        write(art, new File(out, "drawable-nodpi/ic_launcher_monochrome.png"));
    }
}

package cn.normanclub.business;

import cn.normanclub.common.ApiException;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import static cn.normanclub.common.ApiException.require;

/** Validates and re-encodes uploaded game icons as clean 128x128 max PNG images (preserving transparency). */
final class GameIconImage {
    private static final int MAX_INPUT_BYTES = 64 * 1024;
    private static final int MAX_OUTPUT_BYTES = 64 * 1024;
    private static final int MAX_INPUT_DIMENSION = 512;
    private static final int TARGET_DIMENSION = 128;

    static byte[] decode(String input) {
        String raw = input == null ? "" : input.trim();
        int comma = raw.indexOf(',');
        require(comma > 0 && raw.startsWith("data:image/"), 400, "请上传 PNG 或 JPG 格式的游戏图标");
        String header = raw.substring(0, comma).toLowerCase();
        require(header.equals("data:image/png;base64") || header.equals("data:image/jpeg;base64") || header.equals("data:image/jpg;base64"),
            400, "仅支持 PNG 或 JPG 格式的游戏图标");
        String b64 = raw.substring(comma + 1);
        require(b64.length() <= (MAX_INPUT_BYTES + 2) / 3 * 4 + 16, 400, "游戏图标文件过大，请压缩至 48 KB 以内");
        try {
            byte[] data = Base64.getDecoder().decode(b64);
            require(data.length >= 16 && data.length <= MAX_INPUT_BYTES, 400, "游戏图标文件不完整或过大");
            try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
                require(readers.hasNext(), 400, "游戏图标格式无效，请重新选择");
                ImageReader reader = readers.next();
                try {
                    String format = reader.getFormatName().toLowerCase();
                    require(format.equals("png") || format.equals("jpeg") || format.equals("jpg"),
                        400, "仅支持 PNG 或 JPG 格式的游戏图标");
                    reader.setInput(stream, true, true);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    require(width >= 16 && height >= 16 && width <= MAX_INPUT_DIMENSION && height <= MAX_INPUT_DIMENSION,
                        400, "游戏图标尺寸需在 16×16 至 512×512 像素之间");
                    BufferedImage src = reader.read(0);
                    require(src != null, 400, "游戏图标读取失败");
                    int outW = Math.min(width, TARGET_DIMENSION);
                    int outH = Math.min(height, TARGET_DIMENSION);
                    if (width > TARGET_DIMENSION || height > TARGET_DIMENSION) {
                        double scale = Math.min((double) TARGET_DIMENSION / width, (double) TARGET_DIMENSION / height);
                        outW = Math.max(16, (int) Math.round(width * scale));
                        outH = Math.max(16, (int) Math.round(height * scale));
                    }
                    BufferedImage clean = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = clean.createGraphics();
                    try {
                        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        g.drawImage(src, 0, 0, outW, outH, null);
                    } finally {
                        g.dispose();
                    }
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    require(ImageIO.write(clean, "PNG", out), 400, "游戏图标处理失败");
                    byte[] encoded = out.toByteArray();
                    require(encoded.length <= MAX_OUTPUT_BYTES, 400, "游戏图标处理后过大，请更换更简洁的图标");
                    return encoded;
                } finally {
                    reader.dispose();
                }
            }
        } catch (IllegalArgumentException | IOException ex) {
            throw new ApiException(400, "游戏图标格式无效，请重新选择");
        }
    }
}

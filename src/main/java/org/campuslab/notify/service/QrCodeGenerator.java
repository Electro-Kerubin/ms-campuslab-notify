package org.campuslab.notify.service;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

import javax.imageio.ImageIO;

import com.itextpdf.text.pdf.BarcodeQRCode;
import org.springframework.stereotype.Component;

/** Imagen PNG de un código QR (usa el generador de iText, que ya se ocupa para los PDF). */
@Component
public class QrCodeGenerator {

    private static final int SIZE = 360;

    public byte[] png(String content) {
        Image code = new BarcodeQRCode(content, SIZE, SIZE, null).createAwtImage(Color.BLACK, Color.WHITE);
        BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.drawImage(code, 0, 0, SIZE, SIZE, Color.WHITE, null);
        graphics.dispose();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}

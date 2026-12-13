package org.campuslab.notify.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;
import org.campuslab.notify.domain.model.EmailPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mail.javamail.JavaMailSender;

class EmailNotificationServiceTest {

    @TempDir
    Path previews;

    private final JavaMailSender sender = mock(JavaMailSender.class);
    private MimeMessage message;

    @BeforeEach
    void setUp() {
        message = new MimeMessage(Session.getInstance(new Properties()));
        when(sender.createMimeMessage()).thenReturn(message);
    }

    private EmailNotificationService service(String host, String allowedTo) {
        return new EmailNotificationService(sender, new QrCodeGenerator(), host, "lab@duocuc.cl", allowedTo,
                previews.toString(), "https://lab.cl/");
    }

    private static EmailPayload payload(String status) {
        return EmailPayload.builder().bookingId(381L).to("ana@duocuc.cl").status(status)
                .motivo("Tu reserva fue registrada").studentName("Ana <b>Torres</b>").resourceName("Microscopio")
                .startTime("2026-12-20T09:00").endTime("2026-12-20T10:30").purpose("Práctica").build();
    }

    @Test
    void elCorreoLlevaLosDatosYUnQrLegibleQueApuntaAlEscaneo() throws Exception {
        service("smtp.ejemplo.cl", "ana@duocuc.cl").send(payload("SOLICITADA"));

        verify(sender).send(message);
        message.saveChanges();
        assertThat(message.getSubject()).isEqualTo("CampusLab · Reserva #381: Tu reserva fue registrada");
        String html = find(message, "text/html").getContent().toString();
        assertThat(html).contains("cid:qr", "Microscopio", "20-12-2026 09:00", "20-12-2026 10:30",
                        "Ana &lt;b&gt;Torres&lt;/b&gt;")
                .doesNotContain("<b>Torres");

        byte[] png = find(message, "image/png").getInputStream().readAllBytes();
        var bitmap = new BinaryBitmap(new HybridBinarizer(
                new BufferedImageLuminanceSource(ImageIO.read(new ByteArrayInputStream(png)))));
        assertThat(new QRCodeReader().decode(bitmap).getText()).isEqualTo("https://lab.cl/scan/381");
    }

    @Test
    void sinServidorOConDestinatarioNoAutorizadoNoSeEnviaYQuedaUnaCopia() throws Exception {
        service("", "*").send(payload("APROBADA"));
        service("smtp.ejemplo.cl", "otro@duocuc.cl").send(payload("SOLICITADA"));
        service("smtp.ejemplo.cl", "").send(payload("CANCELADA"));

        verify(sender, never()).send(any(MimeMessage.class));
        assertThat(previews.resolve("reserva-381-APROBADA.eml")).exists();
        assertThat(previews.resolve("reserva-381-SOLICITADA.eml")).exists();
        assertThat(Files.readString(previews.resolve("reserva-381-CANCELADA.eml"), StandardCharsets.ISO_8859_1))
                .doesNotContain("image/png");
    }

    @Test
    void conAsteriscoSeEnviaACualquiera() {
        service("smtp.ejemplo.cl", "*").send(payload("DEVUELTA"));
        verify(sender).send(message);
    }

    /** Primera parte del mensaje con ese tipo de contenido. */
    private static Part find(Part part, String mimeType) throws Exception {
        if (part.isMimeType(mimeType)) return part;
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                Part found = find(multipart.getBodyPart(i), mimeType);
                if (found != null) return found;
            }
        }
        return null;
    }
}

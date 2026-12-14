package org.campuslab.notify.service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.campuslab.notify.domain.model.EmailPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

/**
 * Lógica de negocio del envío de emails al estudiante. No sabe nada de RabbitMQ.
 *
 * El correo de una reserva registrada o aprobada lleva su QR, para mostrarlo al retirar sin iniciar sesión.
 *
 * Solo sale por SMTP si hay servidor configurado (MAIL_HOST) y el destinatario está autorizado (MAIL_ALLOWED_TO,
 * correos separados por coma, o "*" para todos). Si no, el correo se guarda como archivo .eml para revisarlo: así los
 * datos de demostración no terminan en buzones de personas reales.
 */
@Service
public class EmailNotificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailNotificationService.class);

    private static final Set<String> STATUSES_WITH_QR = Set.of("SOLICITADA", "APROBADA");
    private static final Map<String, String> STATUS_LABELS = Map.of(
            "SOLICITADA", "Solicitada (pendiente de aprobación)", "APROBADA", "Aprobada",
            "EN_PREPARACION", "En preparación", "EN_USO", "En uso",
            "DEVUELTA", "Devuelta", "CANCELADA", "Cancelada");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    private final JavaMailSender mailSender;
    private final QrCodeGenerator qrCodes;
    private final String host;
    private final String from;
    private final Set<String> allowedTo;
    private final Path previewDir;
    private final String frontendUrl;

    public EmailNotificationService(JavaMailSender mailSender, QrCodeGenerator qrCodes,
                                    @Value("${spring.mail.host:}") String host,
                                    @Value("${campuslab.notify.mail.from:no-reply@campuslab.local}") String from,
                                    @Value("${campuslab.notify.mail.allowed-to:}") String allowedTo,
                                    @Value("${campuslab.notify.mail.preview-dir:target/correos}") String previewDir,
                                    @Value("${campuslab.notify.mail.frontend-url:http://localhost:4200}") String frontendUrl) {
        this.mailSender = mailSender;
        this.qrCodes = qrCodes;
        this.host = host.trim();
        this.from = from.isBlank() ? "no-reply@campuslab.local" : from.trim();
        this.allowedTo = Set.copyOf(Arrays.stream(allowedTo.toLowerCase().split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList());
        this.previewDir = Path.of(previewDir);
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    /** Archivo que acompaña a un correo (p. ej. el PDF del vale de retiro). */
    public record Attachment(String fileName, String contentType, byte[] content) {
    }

    public void send(EmailPayload payload) {
        send(payload, null);
    }

    public void send(EmailPayload payload, Attachment attachment) {
        // bookings no manda asunto: se usa el motivo del cambio de estado
        String subject = payload.getSubject() != null ? payload.getSubject() : payload.getMotivo();
        log.info("Procesando email para {}, asunto: {}", payload.getTo(), subject);
        MimeMessage message = compose(payload, subject, attachment);
        if (canSendTo(payload.getTo())) {
            // Si el servidor falla, la excepción llega al consumidor, que reintenta y deja el mensaje en la DLQ
            mailSender.send(message);
            log.info("Email enviado a {}", payload.getTo());
        } else {
            savePreview(payload, message);
        }
    }

    private boolean canSendTo(String to) {
        return !host.isEmpty() && (allowedTo.contains("*") || allowedTo.contains(to.trim().toLowerCase()));
    }

    private MimeMessage compose(EmailPayload payload, String subject, Attachment attachment) {
        boolean withQr = payload.getBookingId() != null && STATUSES_WITH_QR.contains(String.valueOf(payload.getStatus()));
        String title = subject != null ? subject : "Aviso de CampusLab";
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(from);
            helper.setTo(payload.getTo());
            helper.setSubject(payload.getBookingId() == null ? title
                    : "CampusLab · Reserva #" + payload.getBookingId() + ": " + title);
            helper.setText(plainText(payload, title, withQr), html(payload, title, withQr));
            if (withQr) {
                ByteArrayResource png = new ByteArrayResource(qrCodes.png(frontendUrl + "/scan/" + payload.getBookingId()));
                helper.addInline("qr", png, "image/png");
                // También adjunto: algunos clientes no muestran las imágenes incrustadas
                helper.addAttachment("reserva-" + payload.getBookingId() + "-qr.png", png, "image/png");
            }
            if (attachment != null) {
                helper.addAttachment(attachment.fileName(), new ByteArrayResource(attachment.content()),
                        attachment.contentType());
            }
            return message;
        } catch (MessagingException ex) {
            throw new IllegalStateException("No se pudo armar el correo de la reserva " + payload.getBookingId(), ex);
        }
    }

    private Map<String, String> details(EmailPayload p) {
        Map<String, String> rows = new LinkedHashMap<>();
        if (p.getBookingId() != null) rows.put("Reserva", "#" + p.getBookingId());
        if (p.getResourceName() != null) rows.put("Recurso", p.getResourceName());
        if (p.getStartTime() != null) rows.put("Inicio", dateTime(p.getStartTime()));
        if (p.getEndTime() != null) rows.put("Término", dateTime(p.getEndTime()));
        if (p.getPurpose() != null) rows.put("Propósito", p.getPurpose());
        if (p.getStatus() != null) rows.put("Estado", STATUS_LABELS.getOrDefault(p.getStatus(), p.getStatus()));
        return rows;
    }

    private static String greeting(EmailPayload p) {
        return p.getStudentName() == null || p.getStudentName().isBlank() ? "Hola," : "Hola " + p.getStudentName() + ",";
    }

    private static String dateTime(String iso) {
        try {
            return LocalDateTime.parse(iso).format(DATE_TIME);
        } catch (DateTimeParseException ex) {
            return iso;
        }
    }

    private String plainText(EmailPayload payload, String title, boolean withQr) {
        StringBuilder text = new StringBuilder(greeting(payload)).append("\n\n").append(title).append(".\n\n");
        if (payload.getBody() != null) text.append(payload.getBody()).append("\n\n");
        details(payload).forEach((k, v) -> text.append(k).append(": ").append(v).append('\n'));
        if (withQr) text.append("\nTu código QR va adjunto. Muéstralo al retirar.\n");
        return text.toString();
    }

    private String html(EmailPayload payload, String title, boolean withQr) {
        StringBuilder html = new StringBuilder("<div style=\"font-family:Arial,sans-serif;max-width:520px;color:#1f2937\">")
                .append("<h2 style=\"border-top:4px solid #5cb85c;padding-top:12px;font-size:18px\">CampusLab</h2>")
                .append("<p>").append(escape(greeting(payload))).append("</p>")
                .append("<p><strong>").append(escape(title)).append("</strong></p>");
        if (payload.getBody() != null) html.append("<p>").append(escape(payload.getBody())).append("</p>");
        html.append("<table style=\"border-collapse:collapse;font-size:14px\">");
        details(payload).forEach((k, v) -> html.append("<tr><td style=\"padding:4px 12px 4px 0;color:#6b7280\">")
                .append(escape(k)).append("</td><td style=\"padding:4px 0\">").append(escape(v)).append("</td></tr>"));
        html.append("</table>");
        if (withQr) {
            html.append("<p style=\"margin-top:16px\">Muestra este código al retirar. No necesitas iniciar sesión.</p>")
                    .append("<img src=\"cid:qr\" alt=\"Código QR de la reserva #").append(payload.getBookingId())
                    .append("\" width=\"240\" height=\"240\">");
        }
        return html.append("</div>").toString();
    }

    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text, "UTF-8");
    }

    private void savePreview(EmailPayload payload, MimeMessage message) {
        String name = (payload.getBookingId() == null ? "aviso" : "reserva-" + payload.getBookingId())
                + "-" + payload.getStatus() + ".eml";
        try {
            Files.createDirectories(previewDir);
            Path file = previewDir.resolve(name.replaceAll("[^A-Za-z0-9._-]", "_"));
            try (OutputStream out = Files.newOutputStream(file)) {
                message.writeTo(out);
            }
            log.info("Email NO enviado ({}): copia en {}",
                    host.isEmpty() ? "sin MAIL_HOST" : "destinatario fuera de MAIL_ALLOWED_TO", file.toAbsolutePath());
        } catch (IOException | MessagingException ex) {
            log.warn("Email no enviado y no se pudo guardar la copia {}: {}", name, ex.getMessage());
        }
    }
}

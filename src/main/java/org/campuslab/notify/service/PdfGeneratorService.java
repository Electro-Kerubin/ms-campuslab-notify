package org.campuslab.notify.service;

import com.itextpdf.text.BaseColor;
import com.itextpdf.text.Document;
import com.itextpdf.text.DocumentException;
import com.itextpdf.text.Element;
import com.itextpdf.text.Font;
import com.itextpdf.text.Image;
import com.itextpdf.text.Paragraph;
import com.itextpdf.text.Phrase;
import com.itextpdf.text.Rectangle;
import com.itextpdf.text.pdf.PdfPCell;
import com.itextpdf.text.pdf.PdfPTable;
import com.itextpdf.text.pdf.PdfWriter;
import org.campuslab.notify.domain.model.VoucherPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/** Arma el PDF del vale de retiro y del acta de devolución. No sabe nada de RabbitMQ ni del correo. */
@Service
public class PdfGeneratorService {

    public static final String ACTA_DEVOLUCION = "ACTA_DEVOLUCION";

    private static final Logger log = LoggerFactory.getLogger(PdfGeneratorService.class);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");
    private static final BaseColor GREEN = new BaseColor(92, 184, 92);
    private static final BaseColor GRAY = new BaseColor(107, 114, 128);

    private final QrCodeGenerator qrCodes;
    private final String frontendUrl;

    public PdfGeneratorService(QrCodeGenerator qrCodes,
                               @Value("${campuslab.notify.mail.frontend-url:http://localhost:4200}") String frontendUrl) {
        this.qrCodes = qrCodes;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    public static String title(VoucherPayload payload) {
        return ACTA_DEVOLUCION.equals(payload.getActionType()) ? "Acta de devolución" : "Vale de retiro";
    }

    public static String fileName(VoucherPayload payload) {
        String prefix = ACTA_DEVOLUCION.equals(payload.getActionType()) ? "acta-devolucion" : "vale-retiro";
        return prefix + "-reserva-" + payload.getBookingId() + ".pdf";
    }

    public byte[] generateVoucher(VoucherPayload payload) {
        log.info("Generando PDF de {} para la reserva {}", payload.getActionType(), payload.getBookingId());
        boolean returned = ACTA_DEVOLUCION.equals(payload.getActionType());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document();
        try {
            PdfWriter.getInstance(document, out);
            document.addTitle(title(payload) + " · Reserva #" + payload.getBookingId());
            document.open();

            document.add(new Paragraph("CampusLab", new Font(Font.FontFamily.HELVETICA, 22, Font.BOLD, GREEN)));
            Paragraph heading = new Paragraph(title(payload) + " · Reserva #" + payload.getBookingId(),
                    new Font(Font.FontFamily.HELVETICA, 15, Font.BOLD));
            heading.setSpacingAfter(16);
            document.add(heading);

            PdfPTable table = new PdfPTable(new float[] {1, 3});
            table.setWidthPercentage(100);
            row(table, "Solicitante", payload.getStudentName());
            row(table, "Correo", payload.getStudentEmail());
            row(table, "Recurso", payload.getResourceName());
            row(table, "Inicio", dateTime(payload.getStartTime()));
            row(table, "Término", dateTime(payload.getEndTime()));
            row(table, "Propósito", payload.getPurpose());
            row(table, "Emitido", LocalDateTime.now().format(DATE_TIME));
            document.add(table);

            Paragraph note = new Paragraph(returned
                    ? "Se deja constancia de que el recurso fue devuelto al laboratorio."
                    : "Quien solicita declara recibir el recurso y se compromete a devolverlo en el horario indicado.",
                    new Font(Font.FontFamily.HELVETICA, 11));
            note.setSpacingBefore(18);
            document.add(note);

            Image qr = Image.getInstance(qrCodes.png(frontendUrl + "/scan/" + payload.getBookingId()));
            qr.scaleToFit(130, 130);
            qr.setSpacingBefore(12);
            document.add(qr);

            PdfPTable signatures = new PdfPTable(2);
            signatures.setWidthPercentage(100);
            signatures.setSpacingBefore(50);
            signature(signatures, "Firma de quien solicita");
            signature(signatures, "Firma del técnico");
            document.add(signatures);
            document.close();
        } catch (DocumentException | IOException ex) {
            throw new IllegalStateException("No se pudo generar el PDF de la reserva " + payload.getBookingId(), ex);
        }
        return out.toByteArray();
    }

    private static void row(PdfPTable table, String label, String value) {
        if (value == null || value.isBlank()) return;
        PdfPCell name = new PdfPCell(new Phrase(label, new Font(Font.FontFamily.HELVETICA, 10, Font.NORMAL, GRAY)));
        PdfPCell content = new PdfPCell(new Phrase(value, new Font(Font.FontFamily.HELVETICA, 11)));
        for (PdfPCell cell : new PdfPCell[] {name, content}) {
            cell.setBorder(Rectangle.BOTTOM);
            cell.setBorderColor(BaseColor.LIGHT_GRAY);
            cell.setPadding(7);
            table.addCell(cell);
        }
    }

    private static void signature(PdfPTable table, String label) {
        PdfPCell cell = new PdfPCell(new Phrase("______________________\n" + label,
                new Font(Font.FontFamily.HELVETICA, 10, Font.NORMAL, GRAY)));
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setHorizontalAlignment(Element.ALIGN_CENTER);
        table.addCell(cell);
    }

    private static String dateTime(String iso) {
        if (iso == null) return null;
        try {
            return LocalDateTime.parse(iso).format(DATE_TIME);
        } catch (DateTimeParseException ex) {
            return iso;
        }
    }
}

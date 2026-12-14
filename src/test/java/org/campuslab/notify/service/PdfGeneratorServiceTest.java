package org.campuslab.notify.service;

import com.itextpdf.text.pdf.PdfReader;
import com.itextpdf.text.pdf.parser.PdfTextExtractor;
import org.campuslab.notify.domain.model.VoucherPayload;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class PdfGeneratorServiceTest {

    private final PdfGeneratorService service = new PdfGeneratorService(new QrCodeGenerator(), "https://campus.test/");

    @Test
    void elValeDeRetiroEsUnPdfConLosDatosDeLaReserva() throws IOException {
        String text = text(VoucherPayload.builder().bookingId(12L).actionType("VALE_RETIRO")
                .studentName("Valentina Sepúlveda").studentEmail("v@duocuc.cl").resourceName("Microscopio Zeiss")
                .startTime("2026-12-14T10:00").endTime("2026-12-14T12:00").purpose("Práctica").build());

        assertThat(text).contains("Vale de retiro", "#12", "Valentina Sepúlveda", "Microscopio Zeiss",
                "14-12-2026 10:00", "Práctica", "Firma del técnico");
    }

    @Test
    void elActaDeDevolucionTieneSuPropioTituloYNombreDeArchivo() throws IOException {
        VoucherPayload payload = VoucherPayload.builder().bookingId(7L).actionType("ACTA_DEVOLUCION").build();

        assertThat(text(payload)).contains("Acta de devolución", "fue devuelto");
        assertThat(PdfGeneratorService.fileName(payload)).isEqualTo("acta-devolucion-reserva-7.pdf");
    }

    private String text(VoucherPayload payload) throws IOException {
        PdfReader reader = new PdfReader(service.generateVoucher(payload));
        try {
            return PdfTextExtractor.getTextFromPage(reader, 1);
        } finally {
            reader.close();
        }
    }
}

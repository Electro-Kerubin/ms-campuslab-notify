package org.campuslab.notify.messaging.consumer;

import java.io.IOException;

import com.rabbitmq.client.Channel;
import org.campuslab.notify.domain.model.MessageEnvelope;
import org.campuslab.notify.domain.model.EmailPayload;
import org.campuslab.notify.domain.model.VoucherPayload;
import org.campuslab.notify.messaging.support.ConsumerSupport;
import org.campuslab.notify.service.EmailNotificationService;
import org.campuslab.notify.service.PdfGeneratorService;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/** Dominio voucher: generación de PDF de vale de retiro / acta de devolución (cola voucher). */
@Component
public class VoucherConsumer extends AbstractCommandConsumer<VoucherPayload> {

    private final PdfGeneratorService pdfGeneratorService;

    private final EmailNotificationService emailService;

    public VoucherConsumer(ConsumerSupport support, PdfGeneratorService pdfGeneratorService,
                           EmailNotificationService emailService) {
        super("voucher", support);
        this.pdfGeneratorService = pdfGeneratorService;
        this.emailService = emailService;
    }

    @RabbitListener(queues = "${campuslab.messaging.queues.voucher.name}", ackMode = "MANUAL")
    public void consume(
            MessageEnvelope<VoucherPayload> envelope,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        handle(envelope, channel, deliveryTag);
    }

    @Override
    protected void process(VoucherPayload payload) {
        byte[] pdf = pdfGeneratorService.generateVoucher(payload);
        if (payload.getStudentEmail() == null || payload.getStudentEmail().isBlank()) {
            return;
        }
        boolean returned = PdfGeneratorService.ACTA_DEVOLUCION.equals(payload.getActionType());
        emailService.send(EmailPayload.builder()
                        .bookingId(payload.getBookingId())
                        .to(payload.getStudentEmail())
                        .status(returned ? "DEVUELTA" : "EN_USO")
                        .motivo(returned ? "Devolución registrada. Gracias" : "Vale de retiro")
                        .body("Adjuntamos tu " + PdfGeneratorService.title(payload).toLowerCase() + " en PDF.")
                        .studentName(payload.getStudentName())
                        .resourceName(payload.getResourceName())
                        .startTime(payload.getStartTime())
                        .endTime(payload.getEndTime())
                        .purpose(payload.getPurpose())
                        .build(),
                new EmailNotificationService.Attachment(PdfGeneratorService.fileName(payload), "application/pdf", pdf));
    }
}

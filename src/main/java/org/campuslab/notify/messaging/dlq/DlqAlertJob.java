package org.campuslab.notify.messaging.dlq;

import org.campuslab.notify.domain.model.EmailPayload;
import org.campuslab.notify.dto.DlqStatus;
import org.campuslab.notify.service.DlqStatusService;
import org.campuslab.notify.service.EmailNotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.stream.Collectors;

/**
 * Avisa por correo cuando las colas de error acumulan mensajes. Envía un aviso al llegar al umbral y otro solo si el
 * número sigue creciendo; cuando las colas se vacían vuelve a quedar atento.
 */
@Component
public class DlqAlertJob {

    private static final Logger log = LoggerFactory.getLogger(DlqAlertJob.class);

    private final DlqStatusService statusService;
    private final EmailNotificationService emailService;
    private final String to;
    private final int threshold;
    private int alerted;

    public DlqAlertJob(DlqStatusService statusService, EmailNotificationService emailService,
                       @Value("${campuslab.notify.alert.to:}") String to,
                       @Value("${campuslab.notify.alert.threshold:1}") int threshold) {
        this.statusService = statusService;
        this.emailService = emailService;
        this.to = to.trim();
        this.threshold = Math.max(1, threshold);
    }

    @Scheduled(initialDelayString = "${campuslab.notify.alert.initial-delay-ms:20000}",
            fixedDelayString = "${campuslab.notify.alert.interval-ms:30000}")
    public void check() {
        try {
            DlqStatus status = statusService.getStatus();
            int total = status.totalInDlq();
            if (total < threshold) {
                alerted = 0;
                return;
            }
            if (total <= alerted) {
                return;
            }
            String detail = status.queues().stream()
                    .filter(q -> q.failed() > 0)
                    .map(q -> q.label() + ": " + q.failed() + " en " + q.dlq())
                    .collect(Collectors.joining(", "));
            log.warn("ALERTA: {} mensaje(s) en colas de error ({})", total, detail);
            if (!to.isEmpty()) {
                emailService.send(EmailPayload.builder()
                        .to(to)
                        .status("ALERTA")
                        .subject("CampusLab: " + total + " mensaje(s) en colas de error")
                        .body("Hay mensajes que no se pudieron procesar. " + detail
                                + ". Revísalos en la consola de RabbitMQ; se borran a las 24 horas.")
                        .build());
            }
            alerted = total;
        } catch (Exception ex) {
            log.warn("No se pudo revisar las colas de error: {}", ex.getMessage());
        }
    }
}

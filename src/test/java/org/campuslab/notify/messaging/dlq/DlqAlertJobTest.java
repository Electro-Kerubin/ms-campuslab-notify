package org.campuslab.notify.messaging.dlq;

import org.campuslab.notify.domain.model.EmailPayload;
import org.campuslab.notify.dto.DlqStatus;
import org.campuslab.notify.service.DlqStatusService;
import org.campuslab.notify.service.EmailNotificationService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DlqAlertJobTest {

    private final DlqStatusService status = mock(DlqStatusService.class);
    private final EmailNotificationService email = mock(EmailNotificationService.class);
    private final DlqAlertJob job = new DlqAlertJob(status, email, "admin@duocuc.cl", 2);

    @Test
    void noAvisaBajoElUmbral() {
        failed(1);
        job.check();
        verifyNoInteractions(email);
    }

    @Test
    void avisaUnaVezYSoloRepiteSiCreceOSiSeVacioYVolvio() {
        failed(2);
        job.check();
        job.check();
        verify(email, times(1)).send(any(EmailPayload.class));

        failed(3);
        job.check();
        failed(0);
        job.check();
        failed(2);
        job.check();
        verify(email, times(3)).send(any(EmailPayload.class));
    }

    private void failed(int total) {
        when(status.getStatus()).thenReturn(new DlqStatus(total > 0 ? "ALERT" : "OK", total,
                List.of(new DlqStatus.QueueStatus("Email", "q", "q.dlq", 0, total)), Instant.now()));
    }
}

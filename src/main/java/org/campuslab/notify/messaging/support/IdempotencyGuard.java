package org.campuslab.notify.messaging.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.campuslab.notify.config.MessagingProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Recuerda los eventId ya procesados para que una re-entrega (RabbitMQ entrega
 * "al menos una vez") no repita el efecto: el consumidor solo vuelve a confirmar.
 *
 * Guarda como máximo {@code max-tracked-events} ids (los más antiguos se olvidan),
 * así la memoria no crece sin límite. Es por instancia: con varias réplicas de notify
 * habría que moverlo a un almacén compartido (Redis, base de datos).
 */
@Component
public class IdempotencyGuard {

    private final Set<String> processed;

    private static final Logger log = LoggerFactory.getLogger(IdempotencyGuard.class);

    private final Path file;

    // @Autowired: hay varios constructores y Spring necesita saber cuál usar
    @Autowired
    public IdempotencyGuard(MessagingProperties properties,
                            @Value("${campuslab.notify.idempotency-file:}") String file) {
        this(properties.idempotency().maxTrackedEvents(), file.isBlank() ? null : Path.of(file.trim()));
    }

    /** Solo en memoria. */
    IdempotencyGuard(int maxTrackedEvents) {
        this(maxTrackedEvents, (Path) null);
    }

    IdempotencyGuard(int maxTrackedEvents, Path file) {
        this.file = file;
        Map<String, Boolean> lru = new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > maxTrackedEvents;
            }
        };
        this.processed = Collections.synchronizedSet(Collections.newSetFromMap(lru));
        load();
    }

    /** flow separa los ids por caso de uso (email, prep, voucher). */
    public boolean alreadyProcessed(String flow, String eventId) {
        return processed.contains(key(flow, eventId));
    }

    public void markProcessed(String flow, String eventId) {
        String key = key(flow, eventId);
        if (processed.add(key)) {
            append(key);
        }
    }

    // Recupera lo procesado antes del reinicio y deja el archivo solo con lo que se sigue recordando
    private void load() {
        if (file == null || !Files.exists(file)) return;
        try {
            Files.readAllLines(file).stream().filter(line -> !line.isBlank()).forEach(processed::add);
            synchronized (processed) {
                Files.write(file, processed);
            }
        } catch (IOException ex) {
            log.warn("No se pudo leer el registro de eventos procesados {}: {}", file, ex.getMessage());
        }
    }

    // Si no se puede escribir, el mensaje ya se procesó: se avisa y se sigue con la memoria
    private synchronized void append(String key) {
        if (file == null) return;
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.writeString(file, key + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            log.warn("No se pudo guardar el eventId procesado en {}: {}", file, ex.getMessage());
        }
    }

    private static String key(String flow, String eventId) {
        return flow + ":" + eventId;
    }
}

package cl.duoc.cloud.ticketservice.service;

import cl.duoc.cloud.ticketservice.dto.TicketQueueMessageDTO;
import cl.duoc.cloud.ticketservice.model.TicketQueueRecord;
import cl.duoc.cloud.ticketservice.model.TicketStatus;
import cl.duoc.cloud.ticketservice.repository.TicketQueueRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TicketQueueConsumer {

    private static final Logger log = LoggerFactory.getLogger(TicketQueueConsumer.class);

    private final RabbitTemplate rabbitTemplate;
    private final RabbitAdmin rabbitAdmin;
    private final TicketQueueRecordRepository queueRecordRepository;
    private final TicketQueueProducer ticketQueueProducer;

    @Value("${rabbitmq.queue.main:tickets.queue}")
    private String mainQueue;

    @Value("${rabbitmq.queue.error:tickets.error.queue}")
    private String errorQueue;

    public TicketQueueConsumer(RabbitTemplate rabbitTemplate,
                               RabbitAdmin rabbitAdmin,
                               TicketQueueRecordRepository queueRecordRepository,
                               TicketQueueProducer ticketQueueProducer) {
        this.rabbitTemplate = rabbitTemplate;
        this.rabbitAdmin = rabbitAdmin;
        this.queueRecordRepository = queueRecordRepository;
        this.ticketQueueProducer = ticketQueueProducer;
    }

    public Map<String, Object> consumeMainQueueAndSave() {
        int consumedCount = 0;
        int savedCount = 0;
        int errorCount = 0;
        List<TicketQueueRecord> savedRecords = new ArrayList<>();

        while (true) {
            TicketQueueMessageDTO message = rabbitTemplate.receiveAndConvert(
                    mainQueue,
                    new ParameterizedTypeReference<TicketQueueMessageDTO>() {}
            );
            if (message == null) {
                break;
            }
            consumedCount++;

            try {
                validateMessage(message);
                TicketQueueRecord record = mapToRecord(message);
                TicketQueueRecord saved = queueRecordRepository.save(record);
                savedRecords.add(saved);
                savedCount++;
                log.info("Ticket {} consumido de Cola 1 y guardado en tabla tickets_procesados_cola", message.getTicketId());
            } catch (Exception ex) {
                errorCount++;
                log.error("Error procesando ticket {} desde Cola 1: {}", message.getTicketId(), ex.getMessage());
                ticketQueueProducer.sendToErrorQueue(message, "Error al procesar en consumidor: " + ex.getMessage());
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("status", "SUCCESS");
        result.put("consumedFromQueue1", consumedCount);
        result.put("savedToOracleTable", savedCount);
        result.put("sentToErrorQueue2", errorCount);
        result.put("tableName", "tickets_procesados_cola");
        result.put("savedRecords", savedRecords);
        result.put("message", consumedCount == 0
                ? "No hay mensajes pendientes en Cola 1"
                : "Mensajes consumidos de Cola 1 y almacenados en tabla tickets_procesados_cola");
        return result;
    }

    public Map<String, Object> getQueueStatus() {
        int mainCount = getQueueMessageCount(mainQueue);
        int errorCount = getQueueMessageCount(errorQueue);

        Map<String, Object> status = new HashMap<>();
        status.put("mainQueue", mainQueue);
        status.put("mainQueueMessages", mainCount);
        status.put("errorQueue", errorQueue);
        status.put("errorQueueMessages", errorCount);
        status.put("oracleTableName", "tickets_procesados_cola");
        status.put("oracleTableTotalRecords", queueRecordRepository.count());
        return status;
    }

    public List<TicketQueueRecord> getProcessedRecords() {
        return queueRecordRepository.findAll();
    }

    private int getQueueMessageCount(String queueName) {
        try {
            QueueInformation info = rabbitAdmin.getQueueInfo(queueName);
            return info != null ? info.getMessageCount() : 0;
        } catch (Exception ex) {
            log.warn("No se pudo consultar estado de cola {}: {}", queueName, ex.getMessage());
            return -1;
        }
    }

    private void validateMessage(TicketQueueMessageDTO message) {
        if (message.getTicketId() == null || message.getTicketId().isBlank()) {
            throw new IllegalArgumentException("ticketId es obligatorio");
        }
        if (message.getEventId() == null || message.getEventId().isBlank()) {
            throw new IllegalArgumentException("eventId es obligatorio");
        }
        if (message.getPrice() == null || message.getPrice() < 0) {
            throw new IllegalArgumentException("price debe ser mayor o igual a cero");
        }
    }

    private TicketQueueRecord mapToRecord(TicketQueueMessageDTO message) {
        TicketQueueRecord record = new TicketQueueRecord();
        record.setRecordId("rec-" + UUID.randomUUID().toString().substring(0, 8));
        record.setTicketId(message.getTicketId());
        record.setEventId(message.getEventId());
        record.setEventName(message.getEventName() != null ? message.getEventName() : "Sin nombre");
        record.setUserId(message.getUserId() != null ? message.getUserId() : "general");
        record.setUserName(message.getUserName() != null ? message.getUserName() : "Usuario");
        record.setUserEmail(message.getUserEmail());
        record.setSeatNumber(message.getSeatNumber() != null ? message.getSeatNumber() : "N/A");
        record.setPrice(message.getPrice());
        record.setStatus(message.getStatus() != null ? message.getStatus() : TicketStatus.RESERVED);
        record.setS3Key(message.getS3Key());
        record.setS3Bucket(message.getS3Bucket());
        record.setOperationType(message.getOperation() != null ? message.getOperation() : "GENERATE");
        record.setProcessedAt(LocalDateTime.now());
        return record;
    }
}

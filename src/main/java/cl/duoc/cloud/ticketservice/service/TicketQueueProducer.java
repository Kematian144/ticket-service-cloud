package cl.duoc.cloud.ticketservice.service;

import cl.duoc.cloud.ticketservice.dto.TicketQueueMessageDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class TicketQueueProducer {

    private static final Logger log = LoggerFactory.getLogger(TicketQueueProducer.class);

    private final RabbitTemplate rabbitTemplate;

    @Value("${rabbitmq.exchange.main:tickets.exchange}")
    private String mainExchange;

    @Value("${rabbitmq.exchange.dlx:tickets.dlx.exchange}")
    private String dlxExchange;

    @Value("${rabbitmq.routing-key.main:tickets.routingKey}")
    private String mainRoutingKey;

    @Value("${rabbitmq.routing-key.error:tickets.error}")
    private String errorRoutingKey;

    public TicketQueueProducer(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    public void sendToMainQueue(TicketQueueMessageDTO message) {
        try {
            rabbitTemplate.convertAndSend(mainExchange, mainRoutingKey, message);
            log.info("Mensaje enviado a Cola 1 para ticket {}", message.getTicketId());
        } catch (Exception ex) {
            log.error("Fallo al enviar a Cola 1 para ticket {}: {}", message.getTicketId(), ex.getMessage());
            sendToErrorQueue(message, "Error al enviar a Cola 1: " + ex.getMessage());
        }
    }

    public void sendToErrorQueue(TicketQueueMessageDTO message, String errorReason) {
        message.setOperation("ERROR");
        message.setErrorMessage(errorReason);
        rabbitTemplate.convertAndSend(dlxExchange, errorRoutingKey, message);
        log.warn("Mensaje enviado a Cola 2 de errores para ticket {}: {}", message.getTicketId(), errorReason);
    }
}

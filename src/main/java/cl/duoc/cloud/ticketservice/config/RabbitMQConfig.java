package cl.duoc.cloud.ticketservice.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.retry.policy.SimpleRetryPolicy;

@Configuration
public class RabbitMQConfig {

    @Value("${rabbitmq.exchange.main:tickets.exchange}")
    private String mainExchange;

    @Value("${rabbitmq.exchange.dlx:tickets.dlx.exchange}")
    private String dlxExchange;

    @Value("${rabbitmq.queue.main:tickets.queue}")
    private String mainQueue;

    @Value("${rabbitmq.queue.error:tickets.error.queue}")
    private String errorQueue;

    @Value("${rabbitmq.routing-key.main:tickets.routingKey}")
    private String mainRoutingKey;

    @Value("${rabbitmq.routing-key.error:tickets.error}")
    private String errorRoutingKey;

    @Bean
    public DirectExchange ticketsExchange() {
        return new DirectExchange(mainExchange, true, false);
    }

    @Bean
    public DirectExchange ticketsDlxExchange() {
        return new DirectExchange(dlxExchange, true, false);
    }

    @Bean
    public Queue ticketsQueue() {
        return QueueBuilder.durable(mainQueue)
                .withArgument("x-dead-letter-exchange", dlxExchange)
                .withArgument("x-dead-letter-routing-key", errorRoutingKey)
                .build();
    }

    @Bean
    public Queue ticketsErrorQueue() {
        return QueueBuilder.durable(errorQueue).build();
    }

    @Bean
    public Binding ticketsQueueBinding() {
        return BindingBuilder.bind(ticketsQueue())
                .to(ticketsExchange())
                .with(mainRoutingKey);
    }

    @Bean
    public Binding ticketsErrorQueueBinding() {
        return BindingBuilder.bind(ticketsErrorQueue())
                .to(ticketsDlxExchange())
                .with(errorRoutingKey);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return new Jackson2JsonMessageConverter(mapper);
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(jsonMessageConverter());
        return template;
    }

    @Bean
    public RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
        return new RabbitAdmin(connectionFactory);
    }

    @Bean
    public RetryOperationsInterceptor retryInterceptor() {
        SimpleRetryPolicy retryPolicy = new SimpleRetryPolicy(3);
        return RetryInterceptorBuilder.stateless()
                .retryPolicy(retryPolicy)
                .recoverer(new RejectAndDontRequeueRecoverer())
                .build();
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(jsonMessageConverter());
        factory.setAdviceChain(retryInterceptor());
        return factory;
    }
}

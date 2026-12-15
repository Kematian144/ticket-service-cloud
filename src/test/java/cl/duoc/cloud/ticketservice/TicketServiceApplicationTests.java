package cl.duoc.cloud.ticketservice;

import cl.duoc.cloud.ticketservice.dto.EventStatisticsDTO;
import cl.duoc.cloud.ticketservice.dto.TicketQueueMessageDTO;
import cl.duoc.cloud.ticketservice.dto.TicketRequestDTO;
import cl.duoc.cloud.ticketservice.dto.TicketResponseDTO;
import cl.duoc.cloud.ticketservice.dto.TicketUpdateDTO;
import cl.duoc.cloud.ticketservice.model.TicketStatus;
import cl.duoc.cloud.ticketservice.repository.TicketQueueRecordRepository;
import cl.duoc.cloud.ticketservice.service.TicketQueueConsumer;
import cl.duoc.cloud.ticketservice.service.TicketService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

import java.util.List;
import java.util.Map;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TicketServiceApplicationTests {

    @Autowired
    private TicketService ticketService;

    @Autowired
    private TicketQueueConsumer ticketQueueConsumer;

    @Autowired
    private TicketQueueRecordRepository queueRecordRepository;

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private S3Client s3Client;

    @MockBean
    private JwtDecoder jwtDecoder;

    @MockBean
    private RabbitTemplate rabbitTemplate;

    @MockBean
    private RabbitAdmin rabbitAdmin;

    @Test
    void endpointsRequireJwtAndEnforceTwoAzureRoles() throws Exception {
        mockMvc.perform(get("/api/tickets/health"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/tickets/health").with(jwt()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/tickets/history")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_DESCARGA"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/tickets/queue/consume")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_DESCARGA"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/tickets/tkt-001/download")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/tickets/history")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/tickets/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_DESCARGA"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void testFullTicketLifecycleWithJpaEfsS3AndQueue1() {
        Mockito.when(s3Client.putObject(Mockito.any(PutObjectRequest.class), Mockito.any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        Mockito.when(s3Client.getObjectAsBytes(Mockito.any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), "PDF_DATA".getBytes()));

        Mockito.when(s3Client.deleteObject(Mockito.any(DeleteObjectRequest.class)))
                .thenReturn(DeleteObjectResponse.builder().build());

        TicketRequestDTO request = new TicketRequestDTO();
        request.setEventId("evento123");
        request.setEventName("Concierto Cloud Native");
        request.setUserId("usuarioX");
        request.setUserName("Leonardo Meza");
        request.setUserEmail("leonardo@duocuc.cl");
        request.setSeatNumber("A-42");
        request.setPrice(45000.0);

        TicketResponseDTO generated = ticketService.generateTicket(request);
        Assertions.assertNotNull(generated.getTicketId());
        Assertions.assertEquals("duoc-tickets", generated.getS3Bucket());
        Assertions.assertTrue(generated.getS3Key().contains("evento123/usuarioX"));

        Mockito.verify(rabbitTemplate, Mockito.atLeastOnce())
                .convertAndSend(Mockito.eq("tickets.exchange"), Mockito.eq("tickets.routingKey"), Mockito.any(TicketQueueMessageDTO.class));

        byte[] pdf = ticketService.downloadTicketFile(generated.getTicketId(), null, null);
        Assertions.assertNotNull(pdf);
        Assertions.assertTrue(pdf.length > 0);

        TicketUpdateDTO updateDTO = new TicketUpdateDTO();
        updateDTO.setSeatNumber("VIP-01");
        updateDTO.setPrice(65000.0);
        updateDTO.setStatus(TicketStatus.CONFIRMED);

        TicketResponseDTO updated = ticketService.updateTicket(generated.getTicketId(), updateDTO);
        Assertions.assertEquals("VIP-01", updated.getSeatNumber());
        Assertions.assertEquals(TicketStatus.CONFIRMED, updated.getStatus());

        List<TicketResponseDTO> history = ticketService.getTicketHistory("evento123", null, null);
        Assertions.assertFalse(history.isEmpty());

        EventStatisticsDTO stats = ticketService.getEventStatistics("evento123");
        Assertions.assertEquals(1L, stats.getTotalConfirmed());
        Assertions.assertEquals(65000.0, stats.getTotalRevenue());

        ticketService.deleteTicket(generated.getTicketId());
        Assertions.assertTrue(ticketService.getTicketHistory("evento123", null, null).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testQueueConsumerSavesToNewTableAndRoutesErrorsToQueue2() {
        queueRecordRepository.deleteAll();

        TicketQueueMessageDTO validMsg = new TicketQueueMessageDTO();
        validMsg.setTicketId("tkt-cola-01");
        validMsg.setEventId("evento-s8");
        validMsg.setEventName("Festival Cloud");
        validMsg.setUserId("user-01");
        validMsg.setUserName("Leonardo Meza");
        validMsg.setSeatNumber("B-10");
        validMsg.setPrice(30000.0);
        validMsg.setStatus(TicketStatus.RESERVED);
        validMsg.setOperation("GENERATE");

        TicketQueueMessageDTO invalidMsg = new TicketQueueMessageDTO();
        invalidMsg.setTicketId("tkt-cola-err");
        invalidMsg.setEventId("evento-s8");
        invalidMsg.setPrice(-100.0);

        Mockito.when(rabbitTemplate.receiveAndConvert(
                        Mockito.eq("tickets.queue"),
                        Mockito.any(ParameterizedTypeReference.class)))
                .thenReturn(validMsg, invalidMsg, null);

        Map<String, Object> result = ticketQueueConsumer.consumeMainQueueAndSave();

        Assertions.assertEquals(2, result.get("consumedFromQueue1"));
        Assertions.assertEquals(1, result.get("savedToOracleTable"));
        Assertions.assertEquals(1, result.get("sentToErrorQueue2"));
        Assertions.assertEquals(1L, queueRecordRepository.count());

        Mockito.verify(rabbitTemplate, Mockito.times(1))
                .convertAndSend(Mockito.eq("tickets.dlx.exchange"), Mockito.eq("tickets.error"), Mockito.any(TicketQueueMessageDTO.class));
    }
}

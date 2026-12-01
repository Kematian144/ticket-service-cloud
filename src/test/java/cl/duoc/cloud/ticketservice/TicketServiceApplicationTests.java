package cl.duoc.cloud.ticketservice;

import cl.duoc.cloud.ticketservice.dto.*;
import cl.duoc.cloud.ticketservice.model.TicketStatus;
import cl.duoc.cloud.ticketservice.service.TicketService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TicketServiceApplicationTests {

    @Autowired
    private TicketService ticketService;

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private S3Client s3Client;

    @MockBean
    private JwtDecoder jwtDecoder;

    @Test
    void endpointsRequireJwtAuthentication() throws Exception {
        // Sin token JWT debe responder 401 Unauthorized
        mockMvc.perform(get("/api/tickets/health"))
                .andExpect(status().isUnauthorized());

        // Con token JWT valido debe responder 200 OK
        mockMvc.perform(get("/api/tickets/health").with(jwt()))
                .andExpect(status().isOk());
    }

    @Test
    void testFullTicketLifecycleWithJpaEfsAndS3() {
        Mockito.when(s3Client.putObject(Mockito.any(PutObjectRequest.class), Mockito.any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        Mockito.when(s3Client.getObjectAsBytes(Mockito.any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), "PDF_DATA".getBytes()));

        Mockito.when(s3Client.deleteObject(Mockito.any(DeleteObjectRequest.class)))
                .thenReturn(DeleteObjectResponse.builder().build());

        // 1. Generar ticket (guarda en EFS, lee desde EFS, sube a S3 y persiste en BD)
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
        Assertions.assertTrue(generated.getS3Key().contains("evento123/usuarioX"));

        // 2. Descargar ticket desde S3
        byte[] pdf = ticketService.downloadTicketFile(generated.getTicketId(), null, null);
        Assertions.assertNotNull(pdf);
        Assertions.assertTrue(pdf.length > 0);

        // 3. Modificar ticket
        TicketUpdateDTO updateDTO = new TicketUpdateDTO();
        updateDTO.setSeatNumber("VIP-01");
        updateDTO.setPrice(65000.0);
        updateDTO.setStatus(TicketStatus.CONFIRMED);

        TicketResponseDTO updated = ticketService.updateTicket(generated.getTicketId(), updateDTO);
        Assertions.assertEquals("VIP-01", updated.getSeatNumber());
        Assertions.assertEquals(TicketStatus.CONFIRMED, updated.getStatus());

        // 4. Consultar historial en BD
        List<TicketResponseDTO> history = ticketService.getTicketHistory("evento123", null, null);
        Assertions.assertFalse(history.isEmpty());

        // 5. Estadisticas
        EventStatisticsDTO stats = ticketService.getEventStatistics("evento123");
        Assertions.assertEquals(1, stats.getTotalConfirmed());

        // 6. Eliminar ticket
        ticketService.deleteTicket(generated.getTicketId());
        List<TicketResponseDTO> afterDelete = ticketService.getTicketHistory("evento123", null, null);
        Assertions.assertTrue(afterDelete.stream().noneMatch(t -> t.getTicketId().equals(generated.getTicketId())));
    }
}

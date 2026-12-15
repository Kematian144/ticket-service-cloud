package cl.duoc.cloud.ticketservice.controller;

import cl.duoc.cloud.ticketservice.dto.*;
import cl.duoc.cloud.ticketservice.model.TicketQueueRecord;
import cl.duoc.cloud.ticketservice.model.TicketStatus;
import cl.duoc.cloud.ticketservice.service.EfsStorageService;
import cl.duoc.cloud.ticketservice.service.S3StorageService;
import cl.duoc.cloud.ticketservice.service.TicketQueueConsumer;
import cl.duoc.cloud.ticketservice.service.TicketQueueProducer;
import cl.duoc.cloud.ticketservice.service.TicketService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tickets")
@CrossOrigin(origins = "*")
public class TicketController {

    private final TicketService ticketService;
    private final EfsStorageService efsStorageService;
    private final S3StorageService s3StorageService;
    private final TicketQueueConsumer ticketQueueConsumer;
    private final TicketQueueProducer ticketQueueProducer;

    public TicketController(TicketService ticketService,
                            EfsStorageService efsStorageService,
                            S3StorageService s3StorageService,
                            TicketQueueConsumer ticketQueueConsumer,
                            TicketQueueProducer ticketQueueProducer) {
        this.ticketService = ticketService;
        this.efsStorageService = efsStorageService;
        this.s3StorageService = s3StorageService;
        this.ticketQueueConsumer = ticketQueueConsumer;
        this.ticketQueueProducer = ticketQueueProducer;
    }

    // 1. Generar tickets: guarda en EFS, lee desde EFS, sube a S3 y persiste en BD
    @PostMapping("/generate")
    public ResponseEntity<TicketResponseDTO> generateTicket(@Valid @RequestBody TicketRequestDTO request) {
        TicketResponseDTO response = ticketService.generateTicket(request);
        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    // 2. Subir o resincronizar ticket a S3 manualmente
    @PostMapping("/{ticketId}/upload-s3")
    public ResponseEntity<TicketResponseDTO> uploadTicketToS3(@PathVariable String ticketId) {
        TicketResponseDTO response = ticketService.uploadTicketToS3(ticketId);
        return ResponseEntity.ok(response);
    }

    // 3. Descargar ticket por ID desde AWS S3
    @GetMapping("/{ticketId}/download")
    public ResponseEntity<byte[]> downloadTicketById(@PathVariable String ticketId) {
        byte[] pdfBytes = ticketService.downloadTicketFile(ticketId, null, null);
        return buildDownloadResponse(pdfBytes, ticketId + ".pdf");
    }

    // 4. Descargar ticket por evento y usuario desde AWS S3
    @GetMapping("/download")
    public ResponseEntity<byte[]> downloadTicketByParams(
            @RequestParam(required = false) String ticketId,
            @RequestParam(required = false) String eventId,
            @RequestParam(required = false) String userId) {

        byte[] pdfBytes = ticketService.downloadTicketFile(ticketId, eventId, userId);
        String filename = (ticketId != null ? ticketId : (eventId + "_" + userId)) + ".pdf";
        return buildDownloadResponse(pdfBytes, filename);
    }

    // 5. Modificar detalles del ticket (actualiza en BD, EFS y AWS S3)
    @PutMapping("/{ticketId}")
    public ResponseEntity<TicketResponseDTO> updateTicket(
            @PathVariable String ticketId,
            @RequestBody TicketUpdateDTO updateDTO) {
        TicketResponseDTO updated = ticketService.updateTicket(ticketId, updateDTO);
        return ResponseEntity.ok(updated);
    }

    // 6. Eliminar tickets especificos de S3, EFS y BD
    @DeleteMapping("/{ticketId}")
    public ResponseEntity<Map<String, Object>> deleteTicket(@PathVariable String ticketId) {
        ticketService.deleteTicket(ticketId);
        Map<String, Object> response = new HashMap<>();
        response.put("status", "SUCCESS");
        response.put("message", "Ticket " + ticketId + " eliminado de AWS S3, EFS y base de datos");
        return ResponseEntity.ok(response);
    }

    // 7. Consultar historial con filtros en BD
    @GetMapping("/history")
    public ResponseEntity<List<TicketResponseDTO>> getTicketHistory(
            @RequestParam(required = false) String eventId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) TicketStatus status) {
        List<TicketResponseDTO> history = ticketService.getTicketHistory(eventId, userId, status);
        return ResponseEntity.ok(history);
    }

    // 8. Reportar estadisticas de ventas y reservas por evento
    @GetMapping("/statistics/{eventId}")
    public ResponseEntity<EventStatisticsDTO> getEventStatistics(@PathVariable String eventId) {
        EventStatisticsDTO stats = ticketService.getEventStatistics(eventId);
        return ResponseEntity.ok(stats);
    }

    // 9. Consumir mensajes pendientes de Cola 1 y guardarlos en nueva tabla Oracle Cloud
    @PostMapping("/queue/consume")
    public ResponseEntity<Map<String, Object>> consumeQueueAndSaveToOracle() {
        return ResponseEntity.ok(ticketQueueConsumer.consumeMainQueueAndSave());
    }

    // 10. Consultar estado de Cola 1, Cola 2 y registros guardados en Oracle Cloud
    @GetMapping("/queue/status")
    public ResponseEntity<Map<String, Object>> getQueueStatus() {
        return ResponseEntity.ok(ticketQueueConsumer.getQueueStatus());
    }

    // 11. Listar registros procesados en la nueva tabla tickets_procesados_cola
    @GetMapping("/queue/records")
    public ResponseEntity<List<TicketQueueRecord>> getProcessedQueueRecords() {
        return ResponseEntity.ok(ticketQueueConsumer.getProcessedRecords());
    }

    // 12. Enviar mensaje de prueba fallido hacia Cola 2 de errores
    @PostMapping("/queue/test-error")
    public ResponseEntity<Map<String, Object>> sendTestErrorToQueue2(@RequestBody(required = false) TicketQueueMessageDTO payload) {
        TicketQueueMessageDTO msg = payload != null ? payload : new TicketQueueMessageDTO();
        if (msg.getTicketId() == null) {
            msg.setTicketId("tkt-error-test");
        }
        String reason = msg.getErrorMessage() != null ? msg.getErrorMessage() : "Fallo simulado en procesamiento de ticket";
        ticketQueueProducer.sendToErrorQueue(msg, reason);
        Map<String, Object> response = new HashMap<>();
        response.put("status", "ERROR_ROUTED_TO_QUEUE_2");
        response.put("ticketId", msg.getTicketId());
        response.put("errorReason", reason);
        return ResponseEntity.ok(response);
    }

    // 13. Estado, diagnostico y datos del usuario autenticado por JWT
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> healthCheck(@AuthenticationPrincipal Jwt jwt) {
        Map<String, Object> health = new HashMap<>();
        health.put("status", "UP");
        health.put("service", "ticket-service");
        health.put("efsDirectory", efsStorageService.getEfsDirectoryPath());
        health.put("s3Bucket", s3StorageService.getBucketName());

        if (jwt != null) {
            health.put("authenticatedUser", jwt.getSubject());
            health.put("issuer", jwt.getIssuer() != null ? jwt.getIssuer().toString() : "N/A");
            health.put("claims", jwt.getClaims().keySet());
        }
        return ResponseEntity.ok(health);
    }

    private ResponseEntity<byte[]> buildDownloadResponse(byte[] pdfBytes, String filename) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDispositionFormData("attachment", filename);
        headers.setContentLength(pdfBytes.length);
        return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
    }
}

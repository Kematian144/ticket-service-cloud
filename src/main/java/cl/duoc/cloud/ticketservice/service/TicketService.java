package cl.duoc.cloud.ticketservice.service;

import cl.duoc.cloud.ticketservice.dto.*;
import cl.duoc.cloud.ticketservice.model.Ticket;
import cl.duoc.cloud.ticketservice.model.TicketStatus;
import cl.duoc.cloud.ticketservice.repository.TicketRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class TicketService {

    private static final Logger log = LoggerFactory.getLogger(TicketService.class);

    private final TicketRepository ticketRepository;
    private final EfsStorageService efsStorageService;
    private final S3StorageService s3StorageService;
    private final PdfTicketGeneratorService pdfTicketGeneratorService;
    private final TicketQueueProducer ticketQueueProducer;

    public TicketService(TicketRepository ticketRepository,
                         EfsStorageService efsStorageService,
                         S3StorageService s3StorageService,
                         PdfTicketGeneratorService pdfTicketGeneratorService,
                         TicketQueueProducer ticketQueueProducer) {
        this.ticketRepository = ticketRepository;
        this.efsStorageService = efsStorageService;
        this.s3StorageService = s3StorageService;
        this.pdfTicketGeneratorService = pdfTicketGeneratorService;
        this.ticketQueueProducer = ticketQueueProducer;
    }

    // Genera el ticket, lo guarda en EFS, lo lee desde EFS y lo sube a AWS S3
    @Transactional
    public TicketResponseDTO generateTicket(TicketRequestDTO request) {
        String ticketId = "tkt-" + UUID.randomUUID().toString().substring(0, 8);
        LocalDateTime now = LocalDateTime.now();

        Ticket ticket = new Ticket();
        ticket.setTicketId(ticketId);
        ticket.setEventId(request.getEventId());
        ticket.setEventName(request.getEventName());
        ticket.setUserId(request.getUserId());
        ticket.setUserName(request.getUserName());
        ticket.setUserEmail(request.getUserEmail());
        ticket.setSeatNumber(request.getSeatNumber());
        ticket.setPrice(request.getPrice());
        ticket.setStatus(TicketStatus.RESERVED);
        ticket.setCreatedAt(now);
        ticket.setUpdatedAt(now);

        try {
            // 1. Generar PDF en memoria
            byte[] pdfBytes = pdfTicketGeneratorService.generateTicketPdf(ticket);

            // 2. Guardar archivo temporalmente en montaje real EFS (/app/efs)
            String filename = ticketId + ".pdf";
            String efsPath = efsStorageService.saveTicketFile(filename, pdfBytes);
            ticket.setEfsPath(efsPath);

            // 3. Leer el archivo efectivamente desde EFS para enviarlo a S3
            byte[] bytesFromEfs = efsStorageService.readTicketFile(filename);

            // 4. Subir a AWS S3 real con ruta /evento/usuario/ticket.pdf
            String s3Key = s3StorageService.buildS3Key(request.getEventId(), request.getUserId(), ticketId);
            s3StorageService.uploadFile(s3Key, bytesFromEfs, "application/pdf");
            ticket.setS3Key(s3Key);

            // 5. Guardar registro persistente en base de datos
            Ticket saved = ticketRepository.save(ticket);

            // 6. Enviar mensaje del ticket a Cola 1 en RabbitMQ
            TicketQueueMessageDTO queueMsg = buildQueueMessage(saved, "GENERATE");
            ticketQueueProducer.sendToMainQueue(queueMsg);

            TicketResponseDTO response = toResponseDTO(saved);
            response.setMessage("Ticket generado en EFS, subido a AWS S3, persistido en BD y enviado a Cola 1");
            return response;

        } catch (Exception e) {
            log.error("Error al generar ticket: {}", e.getMessage());
            TicketQueueMessageDTO errorMsg = buildQueueMessage(ticket, "GENERATE_ERROR");
            ticketQueueProducer.sendToErrorQueue(errorMsg, e.getMessage());
            throw new RuntimeException("Error al procesar ticket: " + e.getMessage(), e);
        }
    }

    // Lee el archivo desde EFS y lo sube o resincroniza manualmente a AWS S3
    @Transactional
    public TicketResponseDTO uploadTicketToS3(String ticketId) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new IllegalArgumentException("Ticket no encontrado: " + ticketId));

        try {
            String filename = ticketId + ".pdf";
            if (!efsStorageService.fileExists(filename)) {
                byte[] regenerated = pdfTicketGeneratorService.generateTicketPdf(ticket);
                efsStorageService.saveTicketFile(filename, regenerated);
            }

            // Leer desde EFS antes de subir a S3
            byte[] fileBytes = efsStorageService.readTicketFile(filename);

            String s3Key = s3StorageService.buildS3Key(ticket.getEventId(), ticket.getUserId(), ticketId);
            s3StorageService.uploadFile(s3Key, fileBytes, "application/pdf");

            ticket.setS3Key(s3Key);
            ticket.setUpdatedAt(LocalDateTime.now());
            ticketRepository.save(ticket);

            TicketResponseDTO response = toResponseDTO(ticket);
            response.setMessage("Ticket leido desde EFS y subido a AWS S3 con exito");
            return response;
        } catch (Exception e) {
            throw new RuntimeException("Error al subir archivo a AWS S3: " + e.getMessage(), e);
        }
    }

    // Descarga el archivo PDF directamente desde AWS S3
    public byte[] downloadTicketFile(String ticketId, String eventId, String userId) {
        Ticket ticket = null;
        if (ticketId != null && !ticketId.isBlank()) {
            ticket = ticketRepository.findById(ticketId).orElse(null);
        } else if (eventId != null && userId != null) {
            ticket = ticketRepository.findFirstByEventIdIgnoreCaseAndUserIdIgnoreCase(eventId, userId).orElse(null);
        }

        if (ticket == null) {
            throw new IllegalArgumentException("No se encontro ningun ticket con los parametros dados");
        }

        // Descarga directa desde AWS S3 (si falla, se refleja el error real)
        return s3StorageService.downloadFile(ticket.getS3Key());
    }

    // Modifica los detalles del ticket en BD, regenera en EFS y actualiza en AWS S3
    @Transactional
    public TicketResponseDTO updateTicket(String ticketId, TicketUpdateDTO updateDTO) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new IllegalArgumentException("Ticket no encontrado: " + ticketId));

        if (updateDTO.getSeatNumber() != null) ticket.setSeatNumber(updateDTO.getSeatNumber());
        if (updateDTO.getPrice() != null) ticket.setPrice(updateDTO.getPrice());
        if (updateDTO.getStatus() != null) ticket.setStatus(updateDTO.getStatus());
        if (updateDTO.getUserName() != null) ticket.setUserName(updateDTO.getUserName());
        if (updateDTO.getUserEmail() != null) ticket.setUserEmail(updateDTO.getUserEmail());
        ticket.setUpdatedAt(LocalDateTime.now());

        try {
            byte[] updatedPdf = pdfTicketGeneratorService.generateTicketPdf(ticket);

            // Guardar en EFS y leerlo desde EFS
            String filename = ticketId + ".pdf";
            String efsPath = efsStorageService.saveTicketFile(filename, updatedPdf);
            ticket.setEfsPath(efsPath);
            byte[] bytesFromEfs = efsStorageService.readTicketFile(filename);

            // Actualizar objeto en AWS S3
            s3StorageService.updateFile(ticket.getS3Key(), bytesFromEfs, "application/pdf");

            Ticket saved = ticketRepository.save(ticket);

            ticketQueueProducer.sendToMainQueue(buildQueueMessage(saved, "UPDATE"));

            TicketResponseDTO response = toResponseDTO(saved);
            response.setMessage("Ticket modificado en BD, EFS, AWS S3 y enviado a Cola 1");
            return response;

        } catch (Exception e) {
            ticketQueueProducer.sendToErrorQueue(buildQueueMessage(ticket, "UPDATE_ERROR"), e.getMessage());
            throw new RuntimeException("Error al actualizar ticket: " + e.getMessage(), e);
        }
    }

    // Elimina el ticket de AWS S3, EFS y la base de datos
    @Transactional
    public void deleteTicket(String ticketId) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new IllegalArgumentException("Ticket no encontrado: " + ticketId));

        if (ticket.getS3Key() != null) {
            s3StorageService.deleteFile(ticket.getS3Key());
        }

        efsStorageService.deleteTicketFile(ticketId + ".pdf");
        ticketRepository.deleteById(ticketId);
    }

    // Consulta el historial en base de datos con filtros
    public List<TicketResponseDTO> getTicketHistory(String eventId, String userId, TicketStatus status) {
        return ticketRepository.findByFilters(eventId, userId, status).stream()
                .map(this::toResponseDTO)
                .collect(Collectors.toList());
    }

    // Reporta estadisticas de ventas y reservas por evento desde la BD
    public EventStatisticsDTO getEventStatistics(String eventId) {
        List<Ticket> tickets = ticketRepository.findByEventIdIgnoreCase(eventId);
        EventStatisticsDTO stats = new EventStatisticsDTO();
        stats.setEventId(eventId);

        if (tickets.isEmpty()) {
            stats.setEventName("Evento sin registros");
            return stats;
        }

        stats.setEventName(tickets.get(0).getEventName());
        stats.setTotalTickets(tickets.size());

        long reserved = tickets.stream().filter(t -> t.getStatus() == TicketStatus.RESERVED).count();
        long confirmed = tickets.stream().filter(t -> t.getStatus() == TicketStatus.CONFIRMED).count();
        long cancelled = tickets.stream().filter(t -> t.getStatus() == TicketStatus.CANCELLED).count();
        double revenue = tickets.stream()
                .filter(t -> t.getStatus() != TicketStatus.CANCELLED)
                .mapToDouble(Ticket::getPrice)
                .sum();

        stats.setTotalReserved(reserved);
        stats.setTotalConfirmed(confirmed);
        stats.setTotalCancelled(cancelled);
        stats.setTotalRevenue(revenue);
        stats.setAverageTicketPrice(tickets.size() > 0 ? revenue / Math.max(1, (reserved + confirmed)) : 0.0);
        stats.setOccupancyPercentage(Math.min(100.0, ((reserved + confirmed) / 100.0) * 100.0));

        return stats;
    }

    private TicketResponseDTO toResponseDTO(Ticket ticket) {
        TicketResponseDTO dto = new TicketResponseDTO();
        dto.setTicketId(ticket.getTicketId());
        dto.setEventId(ticket.getEventId());
        dto.setEventName(ticket.getEventName());
        dto.setUserId(ticket.getUserId());
        dto.setUserName(ticket.getUserName());
        dto.setUserEmail(ticket.getUserEmail());
        dto.setSeatNumber(ticket.getSeatNumber());
        dto.setPrice(ticket.getPrice());
        dto.setStatus(ticket.getStatus());
        dto.setEfsPath(ticket.getEfsPath());
        dto.setS3Key(ticket.getS3Key());
        dto.setS3Bucket(s3StorageService.getBucketName());
        dto.setCreatedAt(ticket.getCreatedAt());
        dto.setUpdatedAt(ticket.getUpdatedAt());
        return dto;
    }

    private TicketQueueMessageDTO buildQueueMessage(Ticket ticket, String operation) {
        TicketQueueMessageDTO msg = new TicketQueueMessageDTO();
        msg.setTicketId(ticket.getTicketId());
        msg.setEventId(ticket.getEventId());
        msg.setEventName(ticket.getEventName());
        msg.setUserId(ticket.getUserId());
        msg.setUserName(ticket.getUserName());
        msg.setUserEmail(ticket.getUserEmail());
        msg.setSeatNumber(ticket.getSeatNumber());
        msg.setPrice(ticket.getPrice());
        msg.setStatus(ticket.getStatus());
        msg.setEfsPath(ticket.getEfsPath());
        msg.setS3Key(ticket.getS3Key());
        msg.setS3Bucket(s3StorageService.getBucketName());
        msg.setOperation(operation);
        msg.setCreatedAt(ticket.getCreatedAt() != null ? ticket.getCreatedAt() : LocalDateTime.now());
        return msg;
    }
}

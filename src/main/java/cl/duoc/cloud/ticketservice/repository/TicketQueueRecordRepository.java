package cl.duoc.cloud.ticketservice.repository;

import cl.duoc.cloud.ticketservice.model.TicketQueueRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TicketQueueRecordRepository extends JpaRepository<TicketQueueRecord, String> {
    List<TicketQueueRecord> findByEventIdIgnoreCase(String eventId);
    List<TicketQueueRecord> findByTicketId(String ticketId);
}

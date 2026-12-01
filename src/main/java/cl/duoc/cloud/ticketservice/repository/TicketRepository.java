package cl.duoc.cloud.ticketservice.repository;

import cl.duoc.cloud.ticketservice.model.Ticket;
import cl.duoc.cloud.ticketservice.model.TicketStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TicketRepository extends JpaRepository<Ticket, String> {

    Optional<Ticket> findFirstByEventIdIgnoreCaseAndUserIdIgnoreCase(String eventId, String userId);

    List<Ticket> findByEventIdIgnoreCase(String eventId);

    @Query("SELECT t FROM Ticket t WHERE " +
           "(:eventId IS NULL OR LOWER(t.eventId) = LOWER(:eventId)) AND " +
           "(:userId IS NULL OR LOWER(t.userId) = LOWER(:userId)) AND " +
           "(:status IS NULL OR t.status = :status) " +
           "ORDER BY t.createdAt DESC")
    List<Ticket> findByFilters(
            @Param("eventId") String eventId,
            @Param("userId") String userId,
            @Param("status") TicketStatus status);
}

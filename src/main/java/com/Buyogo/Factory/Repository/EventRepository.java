package com.Buyogo.Factory.Repository;

import com.Buyogo.Factory.Model.Event;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface EventRepository extends JpaRepository<Event, Long> {
    
    Optional<Event> findByEventId(String eventId);

    @Query("SELECT e FROM Event e WHERE e.machineId = :machineId " +
           "AND e.eventTime >= :start AND e.eventTime < :end " +
           "ORDER BY e.eventTime")
    List<Event> findByMachineIdAndTimeRange(
        @Param("machineId") String machineId,
        @Param("start") Instant start,
        @Param("end") Instant end
    );

    @Query("SELECT COUNT(e) FROM Event e WHERE e.machineId = :machineId " +
           "AND e.eventTime >= :start AND e.eventTime < :end")
    long countByMachineIdAndTimeRange(
        @Param("machineId") String machineId,
        @Param("start") Instant start,
        @Param("end") Instant end
    );

    @Query("SELECT SUM(e.defectCount) FROM Event e WHERE e.machineId = :machineId " +
           "AND e.eventTime >= :start AND e.eventTime < :end " +
           "AND e.defectCount >= 0")
    Long sumDefectsByMachineIdAndTimeRange(
        @Param("machineId") String machineId,
        @Param("start") Instant start,
        @Param("end") Instant end
    );

    @Query("SELECT e.lineId, SUM(CASE WHEN e.defectCount >= 0 THEN e.defectCount ELSE 0 END) as totalDefects, " +
           "COUNT(e) as eventCount " +
           "FROM Event e WHERE e.factoryId = :factoryId " +
           "AND e.eventTime >= :from AND e.eventTime < :to " +
           "AND e.lineId IS NOT NULL " +
           "GROUP BY e.lineId " +
           "ORDER BY totalDefects DESC")
    List<Object[]> findTopDefectLines(
        @Param("factoryId") String factoryId,
        @Param("from") Instant from,
        @Param("to") Instant to
    );
}


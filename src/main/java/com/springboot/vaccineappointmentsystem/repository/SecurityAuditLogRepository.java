package com.springboot.vaccineappointmentsystem.repository;

import com.springboot.vaccineappointmentsystem.entity.SecurityAuditLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface SecurityAuditLogRepository extends JpaRepository<SecurityAuditLog, Long> {

    long countByEventTypeAndCreateTimeGreaterThanEqual(String eventType, LocalDateTime start);

    long countByEventTypeInAndCreateTimeGreaterThanEqual(List<String> eventTypes, LocalDateTime start);

    @Query("SELECT l.clientIp, COUNT(l) FROM SecurityAuditLog l " +
            "WHERE l.eventType IN :eventTypes AND l.createTime >= :start AND l.clientIp IS NOT NULL " +
            "GROUP BY l.clientIp ORDER BY COUNT(l) DESC")
    List<Object[]> countTopAnomalousIps(@Param("eventTypes") List<String> eventTypes,
                                        @Param("start") LocalDateTime start,
                                        Pageable pageable);

    @Query("SELECT l.targetMasked, COUNT(l) FROM SecurityAuditLog l " +
            "WHERE l.eventType = :eventType AND l.createTime >= :start AND l.targetMasked IS NOT NULL " +
            "GROUP BY l.targetMasked ORDER BY COUNT(l) DESC")
    List<Object[]> countTopTargetByEvent(@Param("eventType") String eventType,
                                         @Param("start") LocalDateTime start,
                                         Pageable pageable);

    List<SecurityAuditLog> findByCreateTimeGreaterThanEqualOrderByCreateTimeDesc(LocalDateTime start, Pageable pageable);
}

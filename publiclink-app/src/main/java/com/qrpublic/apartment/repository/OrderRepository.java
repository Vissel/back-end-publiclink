package com.qrpublic.apartment.repository;

import com.qrpublic.apartment.entity.Order;
import com.qrpublic.apartment.entity.SaleEnvironment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Long> {
    @Transactional
    @Lock(LockModeType.PESSIMISTIC_READ)
    List<Order> findOrdersBySaleEnvironment(SaleEnvironment saleEnvironment);

    /**
     * Locked order rows for the stock check. The environment row is already
     * locked for write by the caller, which also serializes creation when no
     * order row exists yet; this lock keeps the ordering explicit and covers a
     * future caller that does not hold the environment lock.
     */
    @Transactional
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.saleEnvironment = :saleEnvironment")
    List<Order> findOrdersBySaleEnvironmentForUpdate(
            @Param("saleEnvironment") SaleEnvironment saleEnvironment);

    @Transactional
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT o FROM Order o WHERE o.saleEnvironment.envId IN :envIds")
    List<Order> findOrdersByEnvironmentIds(@Param("envIds") List<String> envIds);
}

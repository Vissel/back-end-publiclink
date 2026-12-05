package com.qrpublic.apartment.repository;

import com.qrpublic.apartment.entity.NewsModerationDelivery;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface NewsModerationDeliveryRepository extends JpaRepository<NewsModerationDelivery, Long> {

    Optional<NewsModerationDelivery> findByRequestUuid(String requestUuid);

    List<NewsModerationDelivery> findByRequestUuidIn(Collection<String> requestUuids);
}

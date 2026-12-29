package io.opencelium.core.setup.steps;

import java.util.Optional;

import org.springframework.data.repository.Repository;

public interface AdminMarkerRepository extends Repository<AdminMarkerDocument, String> {

	Optional<AdminMarkerDocument> findById(String tenantId);

	void deleteById(String tenantId);

}

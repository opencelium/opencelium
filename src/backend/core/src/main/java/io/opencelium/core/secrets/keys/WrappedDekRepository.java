package io.opencelium.core.secrets.keys;

import java.util.Optional;

import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.repository.Repository;

public interface WrappedDekRepository extends Repository<WrappedDek, String> {

	@Query(value = "{}", exists = true)
	boolean existsAny();

	Optional<WrappedDek> findFirstByOrderByCreatedAtAsc();

}

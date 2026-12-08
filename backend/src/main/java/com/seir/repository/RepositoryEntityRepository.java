package com.seir.repository;

import com.seir.model.Repository;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RepositoryEntityRepository extends JpaRepository<Repository, Long> {

    Optional<Repository> findByUrlIgnoreCase(String url);

    Optional<Repository> findByRepoKeyIgnoreCase(String repoKey);

    Optional<Repository> findFirstByNameIgnoreCase(String name);

    boolean existsByUrlIgnoreCase(String url);

    boolean existsByRepoKeyIgnoreCase(String repoKey);
}

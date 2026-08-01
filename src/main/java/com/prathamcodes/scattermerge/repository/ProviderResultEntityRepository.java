package com.prathamcodes.scattermerge.repository;

import com.prathamcodes.scattermerge.entity.ProviderResultEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ProviderResultEntityRepository extends JpaRepository<ProviderResultEntity, String> {
    List<ProviderResultEntity> findByJobId(String jobId);
}

package com.autota.server.domain.run.repository;

import com.autota.server.domain.run.entity.Run;
import com.autota.server.domain.run.entity.RunCaseResult;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RunCaseResultRepository extends JpaRepository<RunCaseResult, Long> {
    List<RunCaseResult> findByRunOrderByCaseNoAsc(Run run);
}

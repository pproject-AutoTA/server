package com.autota.server.domain.problem.repository;

import com.autota.server.domain.problem.entity.AwaySummary;
import com.autota.server.domain.problem.entity.Problem;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface AwaySummaryRepository extends JpaRepository<AwaySummary, Long> {
    /** 행을 잠그고 가져온다. 같은 학생·문제의 기록 저장이 겹치지 않게 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AwaySummary s where s.problem = :problem and s.studentId = :studentId")
    Optional<AwaySummary> findForUpdate(Problem problem, Long studentId);

    List<AwaySummary> findByProblem(Problem problem);
}

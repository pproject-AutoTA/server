package com.autota.server.domain.problem.repository;

import com.autota.server.domain.problem.dto.ProblemSummary;
import com.autota.server.domain.problem.entity.Problem;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProblemRepository extends JpaRepository<Problem, Long> {
    long countByAssignmentId(Long assignmentId);

    /** 행을 잠그고 가져온다. 이 문제에 딸린 행을 처음 만드는 요청들을 한 줄로 세울 때 쓴다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Problem p where p.id = :id")
    Optional<Problem> findForUpdateById(Long id);

    /** 여러 과제의 문제를 케이스 수와 함께 한 번에 가져온다. 과제 안 표시 순서대로. */
    @Query("""
            select new com.autota.server.domain.problem.dto.ProblemSummary(
                p.id, p.assignmentId, p.title, p.judgeMode, p.allowResubmit,
                (select count(t) from Testcase t where t.problem = p))
            from Problem p
            where p.assignmentId in :assignmentIds
            order by p.assignmentId, p.orderNo""")
    List<ProblemSummary> findSummariesByAssignmentIds(Collection<Long> assignmentIds);
}

package com.autota.server.domain.problem.repository;

import com.autota.server.domain.problem.entity.AwayEvent;
import com.autota.server.domain.problem.entity.AwayEventType;
import com.autota.server.domain.problem.entity.Problem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AwayEventRepository extends JpaRepository<AwayEvent, Long> {
    /** 학생이 이 문제에 남긴 마지막 기록. */
    Optional<AwayEvent> findFirstByProblemAndStudentIdOrderByIdDesc(Problem problem, Long studentId);

    /** type이 아닌 기록의 수. RETURN을 넘기면 이탈 수다. */
    long countByProblemAndStudentIdAndTypeNot(Problem problem, Long studentId, AwayEventType type);

    /** 문제에 쌓인 모든 학생의 기록. 저장된 순서(시간순)대로. */
    List<AwayEvent> findByProblemOrderById(Problem problem);

    /** 한 학생의 기록만. 저장된 순서(시간순)대로. */
    List<AwayEvent> findByProblemAndStudentIdOrderById(Problem problem, Long studentId);
}

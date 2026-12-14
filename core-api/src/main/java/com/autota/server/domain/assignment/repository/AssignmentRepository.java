package com.autota.server.domain.assignment.repository;

import com.autota.server.domain.assignment.entity.Assignment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;

public interface AssignmentRepository extends JpaRepository<Assignment, Long> {
    List<Assignment> findByCourseIdOrderByDueAtAsc(Long courseId);

    long countByCourseId(Long courseId);

    /** 점수 공개용. 동시에 부른 요청이 공개된 점수를 다시 예약으로 덮지 않게 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Assignment> findForUpdateById(Long id);
}

package com.autota.server.domain.run.repository;

import com.autota.server.domain.run.entity.Run;
import com.autota.server.domain.run.entity.RunStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

public interface RunRepository extends JpaRepository<Run, Long> {

    /** 실행 결과 반영용. 같은 실행의 메시지가 겹쳐 와도 하나씩 반영되도록 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Run> findForUpdateById(Long id);

    /** 한 학생의 마지막 실행 요청. 요청 간격 제한에 쓴다(문제 구분 없이 센다). */
    Optional<Run> findFirstByStudentIdOrderByRequestedAtDescIdDesc(Long studentId);

    /**
     * 실행이 아직 그 상태일 때만 FAILED로 돌린다. 바꾼 행 수를 돌려준다.
     * 읽은 뒤에 상태가 바뀌었으면(시작했거나 끝났으면) 건드리지 않는다.
     * 실제 결과가 뒤늦게 오면 FAILED를 DONE으로 덮어쓴다(RunResultService).
     */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("update Run r "
            + "set r.status = com.autota.server.domain.run.entity.RunStatus.FAILED, r.finishedAt = :now "
            + "where r.id = :id and r.status = :status")
    int failIfStatus(@Param("id") Long id, @Param("status") RunStatus status, @Param("now") Instant now);

    /** cutoff 전에 요청한 실행을 지운다. 케이스 결과는 DB의 ON DELETE CASCADE로 함께 지워진다. */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("delete from Run r where r.requestedAt < :cutoff")
    int deleteRequestedBefore(@Param("cutoff") Instant cutoff);
}

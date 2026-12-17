package com.autota.server.domain.submission.repository;

import com.autota.server.domain.submission.dto.LatestSubmission;
import com.autota.server.domain.submission.dto.StudentLatestSubmission;
import com.autota.server.domain.submission.dto.SubmissionSummary;
import com.autota.server.domain.submission.entity.Submission;
import com.autota.server.domain.submission.entity.SubmissionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SubmissionRepository extends JpaRepository<Submission, Long> {

    /** 채점 결과 반영용. 같은 제출의 메시지가 겹쳐 와도 하나씩 반영되도록 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Submission> findForUpdateById(Long id);

    /** 한 학생이 한 문제에 낸 마지막 제출. 재제출 금지 판정에 쓴다. */
    Optional<Submission> findFirstByProblemIdAndStudentIdOrderBySubmittedAtDescIdDesc(Long problemId, Long studentId);

    /**
     * cutoff 전에 내고 아직 끝나지 않은(PENDING·RUNNING) 제출을 FAILED로 돌린다. 바꾼 행 수를 돌려준다.
     * 실제 결과가 뒤늦게 오면 FAILED를 DONE으로 덮어쓴다(JudgeResultService).
     */
    @Transactional
    @Modifying
    @Query("update Submission s "
            + "set s.status = com.autota.server.domain.submission.entity.SubmissionStatus.FAILED, s.judgedAt = :now "
            + "where s.problemId = :problemId and s.studentId = :studentId "
            + "and s.status in (com.autota.server.domain.submission.entity.SubmissionStatus.PENDING, "
            + "com.autota.server.domain.submission.entity.SubmissionStatus.RUNNING) "
            + "and s.submittedAt < :cutoff")
    int failStaleUnfinished(@Param("problemId") Long problemId, @Param("studentId") Long studentId,
                            @Param("cutoff") Instant cutoff, @Param("now") Instant now);

    /** 한 학생이 한 문제에 낸 제출 이력. 최신순이라 첫 행이 성적 대상(마지막 제출)이다. */
    @Query("select new com.autota.server.domain.submission.dto.SubmissionSummary("
            + "s.id, s.status, s.verdict, s.passedCount, s.submittedAt, coalesce(sc.finalScore, sc.autoScore)) "
            + "from Submission s left join Score sc on sc.submission = s "
            + "where s.studentId = :studentId and s.problemId = :problemId "
            + "order by s.submittedAt desc, s.id desc")
    List<SubmissionSummary> findSummaries(@Param("studentId") Long studentId,
                                          @Param("problemId") Long problemId);

    /** [문제 id, 한 번 이상 제출한 학생 수]. 제출이 없는 문제는 행이 없다. */
    @Query("select s.problemId, count(distinct s.studentId) from Submission s "
            + "where s.problemId in :problemIds group by s.problemId")
    List<Object[]> countStudentsByProblemIds(@Param("problemIds") Collection<Long> problemIds);

    /** 문제별 내 마지막 제출. id는 제출 순서대로 커지므로 가장 큰 id가 마지막 제출이다. code는 읽지 않는다. */
    @Query("select new com.autota.server.domain.submission.dto.LatestSubmission("
            + "s.problemId, s.id, s.status, s.verdict, s.passedCount, s.submittedAt, "
            + "coalesce(sc.finalScore, sc.autoScore)) "
            + "from Submission s left join Score sc on sc.submission = s "
            + "where s.id in (select max(m.id) from Submission m "
            + "where m.studentId = :studentId and m.problemId in :problemIds group by m.problemId)")
    List<LatestSubmission> findLatestByProblemIds(@Param("studentId") Long studentId,
                                                  @Param("problemIds") Collection<Long> problemIds);

    /** 한 문제에 학생마다 낸 마지막 제출과 그 점수. 제출이 없는 학생은 행이 없다. code는 읽지 않는다. */
    @Query("select new com.autota.server.domain.submission.dto.StudentLatestSubmission("
            + "s.studentId, s.id, s.status, s.verdict, s.passedCount, s.submittedAt, sc.autoScore, sc.finalScore, "
            + "s.tamperSuspected) "
            + "from Submission s left join Score sc on sc.submission = s "
            + "where s.id in (select max(m.id) from Submission m "
            + "where m.problemId = :problemId group by m.studentId)")
    List<StudentLatestSubmission> findLatestByProblemId(@Param("problemId") Long problemId);

    /** since 이후에 그 상태로 끝난 제출 수. */
    long countByStatusAndJudgedAtGreaterThanEqual(SubmissionStatus status, Instant since);

    /** since 이후에 채점이 끝난(DONE) 제출의 [제출 시각, 채점 완료 시각]. */
    @Query("select s.submittedAt, s.judgedAt from Submission s "
            + "where s.status = com.autota.server.domain.submission.entity.SubmissionStatus.DONE "
            + "and s.judgedAt >= :since")
    List<Object[]> findJudgeTimesSince(@Param("since") Instant since);
}

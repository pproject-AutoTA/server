package com.autota.server.domain.submission.repository;

import com.autota.server.domain.submission.dto.JudgeFailureInfo;
import com.autota.server.domain.submission.entity.JudgeFailure;
import com.autota.server.domain.submission.entity.Submission;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface JudgeFailureRepository extends JpaRepository<JudgeFailure, Long> {

    /** FAILED였던 제출에 실제 결과가 뒤늦게 왔을 때 실패 이력을 지운다. 이력이 없으면 아무 일도 없다. */
    void deleteBySubmission(Submission submission);

    /** 최신순. 같은 시각이면 나중에 쌓인 행이 먼저다. 제출의 code는 읽지 않는다. */
    @Query(value = "select new com.autota.server.domain.submission.dto.JudgeFailureInfo("
            + "s.id, s.problemId, f.failedAt, f.reason, f.retryCount) "
            + "from JudgeFailure f join f.submission s "
            + "order by f.failedAt desc, f.id desc",
            countQuery = "select count(f) from JudgeFailure f")
    Page<JudgeFailureInfo> findInfos(Pageable pageable);
}

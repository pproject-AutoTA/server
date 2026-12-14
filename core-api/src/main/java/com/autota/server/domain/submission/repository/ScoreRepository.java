package com.autota.server.domain.submission.repository;

import com.autota.server.domain.submission.entity.Score;
import com.autota.server.domain.submission.entity.Submission;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ScoreRepository extends JpaRepository<Score, Long> {
    /** 채점이 끝나지 않았거나 FAILED인 제출은 점수가 없다. */
    Optional<Score> findBySubmission(Submission submission);
}

package com.autota.server.domain.submission.repository;

import com.autota.server.domain.submission.entity.Score;
import com.autota.server.domain.submission.entity.ScoreAdjustment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ScoreAdjustmentRepository extends JpaRepository<ScoreAdjustment, Long> {
    /** 최신순. */
    List<ScoreAdjustment> findByScoreOrderByIdDesc(Score score);
}

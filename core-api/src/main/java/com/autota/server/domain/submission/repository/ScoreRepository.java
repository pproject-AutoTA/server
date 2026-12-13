package com.autota.server.domain.submission.repository;

import com.autota.server.domain.submission.entity.Score;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScoreRepository extends JpaRepository<Score, Long> {
}

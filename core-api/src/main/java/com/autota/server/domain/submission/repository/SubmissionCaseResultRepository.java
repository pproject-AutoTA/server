package com.autota.server.domain.submission.repository;

import com.autota.server.domain.submission.entity.Submission;
import com.autota.server.domain.submission.entity.SubmissionCaseResult;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SubmissionCaseResultRepository extends JpaRepository<SubmissionCaseResult, Long> {
    List<SubmissionCaseResult> findBySubmission(Submission submission);
}

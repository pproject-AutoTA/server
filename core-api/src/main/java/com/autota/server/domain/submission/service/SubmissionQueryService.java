package com.autota.server.domain.submission.service;

import com.autota.server.domain.submission.dto.LatestSubmission;
import com.autota.server.domain.submission.repository.SubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 다른 도메인이 제출 정보를 읽을 때 쓰는 조회 전용 서비스.
 * AssignmentService가 이 클래스를 주입받으므로 순환 의존을 막기 위해 repository만 의존한다(다른 도메인 service 주입 금지).
 */
@Service
@RequiredArgsConstructor
public class SubmissionQueryService {
    private final SubmissionRepository submissionRepository;

    /** 문제별로 한 번 이상 제출한 학생 수. 제출이 없는 문제는 결과에 없다. */
    @Transactional(readOnly = true)
    public Map<Long, Integer> countSubmittedStudents(Collection<Long> problemIds) {
        if (problemIds.isEmpty()) {
            return Map.of();
        }
        return submissionRepository.countStudentsByProblemIds(problemIds).stream()
                .collect(Collectors.toMap(row -> (Long) row[0], row -> ((Long) row[1]).intValue()));
    }

    /** 문제별 내 마지막 제출. 제출이 없는 문제는 결과에 없다. */
    @Transactional(readOnly = true)
    public Map<Long, LatestSubmission> getLatestSubmissions(Long studentId, Collection<Long> problemIds) {
        if (problemIds.isEmpty()) {
            return Map.of();
        }
        return submissionRepository.findLatestByProblemIds(studentId, problemIds).stream()
                .collect(Collectors.toMap(LatestSubmission::problemId, Function.identity()));
    }
}

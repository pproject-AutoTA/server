package com.autota.server.domain.submission.service;

import com.autota.server.domain.submission.dto.JudgeFailureInfo;
import com.autota.server.domain.submission.dto.LatestSubmission;
import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.repository.JudgeFailureRepository;
import com.autota.server.domain.submission.repository.SubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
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
    private final JudgeFailureRepository judgeFailureRepository;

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

    /** 채점 자체가 실패한 제출을 최신순으로. page는 1부터 센다. */
    @Transactional(readOnly = true)
    public Page<JudgeFailureInfo> getJudgeFailures(int page, int size) {
        PageRequest pageable = PageRequest.of(page - 1, size);
        // Hibernate는 offset을 int로 받아 넘치면 예외가 난다. 그만큼 뒤는 어차피 빈 페이지다.
        if (pageable.getOffset() > Integer.MAX_VALUE) {
            return new PageImpl<>(List.of(), pageable, judgeFailureRepository.count());
        }
        return judgeFailureRepository.findInfos(pageable);
    }

    /** since 이후에 채점이 끝난(DONE) 제출 수. 채점 자체가 실패한 제출은 세지 않는다. */
    @Transactional(readOnly = true)
    public int countJudgedSince(Instant since) {
        return (int) submissionRepository.countByStatusAndJudgedAtGreaterThanEqual(SubmissionStatus.DONE, since);
    }

    /** since 이후에 채점이 끝난(DONE) 제출의 평균 채점 시간(제출 → 완료). 없으면 null. */
    @Transactional(readOnly = true)
    public Integer averageJudgeTimeMsSince(Instant since) {
        // JPQL의 시각 뺄셈은 DB마다 달라서 시각만 읽어 여기서 평균을 낸다. 최근 1시간 치라 행 수가 작다.
        var average = submissionRepository.findJudgeTimesSince(since).stream()
                .mapToLong(row -> Duration.between((Instant) row[0], (Instant) row[1]).toMillis())
                .average();
        return average.isPresent() ? (int) Math.round(average.getAsDouble()) : null;
    }
}

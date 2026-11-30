package com.autota.server.domain.problem.service;

import com.autota.server.domain.problem.dto.ProblemSummary;
import com.autota.server.domain.problem.repository.ProblemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

/**
 * 다른 도메인이 문제 정보를 읽을 때 쓰는 조회 전용 서비스.
 * AssignmentService가 이 클래스를 주입받으므로 순환 의존을 막기 위해 repository만 의존한다(다른 도메인 service 주입 금지).
 */
@Service
@RequiredArgsConstructor
public class ProblemQueryService {
    private final ProblemRepository problemRepository;

    /** 과제 id 목록의 문제를 한 번에 돌려준다(과제마다 조회하지 않는다). 과제 안 표시 순서대로. */
    @Transactional(readOnly = true)
    public List<ProblemSummary> getSummaries(Collection<Long> assignmentIds) {
        if (assignmentIds.isEmpty()) {
            return List.of();
        }
        return problemRepository.findSummariesByAssignmentIds(assignmentIds);
    }
}

package com.autota.server.domain.problem.service;

import com.autota.server.domain.assignment.dto.AssignmentInfo;
import com.autota.server.domain.assignment.service.AssignmentQueryService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.entity.AwayEvent;
import com.autota.server.domain.problem.entity.AwayEventType;
import com.autota.server.domain.problem.entity.AwaySummary;
import com.autota.server.domain.problem.entity.Problem;
import com.autota.server.domain.problem.repository.AwayEventRepository;
import com.autota.server.domain.problem.repository.AwaySummaryRepository;
import com.autota.server.domain.problem.repository.ProblemRepository;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** 화면 이탈 기록(PROC-08). 기록은 제출에 묶지 않고 학생·문제 기준으로 쌓는다. */
@Service
@RequiredArgsConstructor
public class AwayEventService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 학생·문제당 저장하는 이탈 수의 상한. */
    private static final int MAX_AWAYS = 100;
    /** 직전 이탈과 이 시간 안에 온 이탈은 같은 이탈로 본다(탭 숨김과 포커스 잃음이 함께 오는 경우). */
    private static final Duration MERGE_WINDOW = Duration.ofSeconds(1);

    private final ProblemRepository problemRepository;
    private final AwayEventRepository eventRepository;
    private final AwaySummaryRepository summaryRepository;
    private final AssignmentQueryService assignmentQueryService;
    private final CourseService courseService;

    /** 이탈·복귀 한 건을 받는다. 저장하지 않는 경우에도 그냥 끝낸다(저장 여부를 학생에게 알리지 않는다). */
    @Transactional
    public void record(Long problemId, AwayEventType type, AuthUser student) {
        Problem problem = problemRepository.findById(problemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROBLEM_NOT_FOUND));
        AssignmentInfo assignment = assignmentQueryService.getInfo(problem.getAssignmentId());
        courseService.checkAccess(assignment.courseId(), student); // 참여하지 않은 수업이면 COURSE-004
        // 전체화면 필수나 과정 기록 수집을 켠 과제에서, 마감 전에만 남긴다. 마감 경계는 제출과 같다(dueAt과 같은 시각까지).
        if (!(assignment.fullscreenRequired() || assignment.activityLogged())
                || LocalDateTime.now(SEOUL).isAfter(assignment.dueAt())) {
            return;
        }
        AwaySummary summary = lockSummary(problem, student.id());
        Instant now = Instant.now(); // 잠근 뒤에 잰다. 겹쳐 들어온 기록도 저장 순서대로 시각이 선다.
        AwayEvent last = eventRepository.findFirstByProblemAndStudentIdOrderByIdDesc(problem, student.id()).orElse(null);
        boolean awayOpen = last != null && last.getType() != AwayEventType.RETURN;
        if (type == AwayEventType.RETURN) {
            // 복귀는 열려 있는 이탈을 닫을 때만 남긴다. 짝이 없는 복귀(연속 복귀, 상한에 걸려 버린 이탈 뒤의 복귀)는 쓸 곳이 없다.
            if (awayOpen) {
                eventRepository.save(AwayEvent.create(problem, student.id(), type, now));
            }
            return;
        }
        // 1초 안에 겹친 이탈은 먼저 온 것만 남긴다. 사이에 복귀가 있었으면 다시 나간 것이라 합치지 않는다.
        if (awayOpen && Duration.between(last.getOccurredAt(), now).compareTo(MERGE_WINDOW) < 0) {
            return;
        }
        summary.markAway(now); // 상한에 걸려 저장하지 않는 이탈도 마지막 이탈 시각에는 반영한다
        if (eventRepository.countByProblemAndStudentIdAndTypeNot(problem, student.id(), AwayEventType.RETURN) < MAX_AWAYS) {
            eventRepository.save(AwayEvent.create(problem, student.id(), type, now));
        }
    }

    /** 요약 행을 잠가 같은 학생·문제의 기록을 한 줄로 세운다. 겹쳐 들어와도 합치기와 상한이 깨지지 않는다. */
    private AwaySummary lockSummary(Problem problem, Long studentId) {
        return summaryRepository.findForUpdate(problem, studentId).orElseGet(() -> {
            // 첫 기록이 겹치면 요약 행을 둘이 만들려 한다. 문제 행을 잠근 뒤 다시 본다.
            problemRepository.findForUpdateById(problem.getId());
            return summaryRepository.findForUpdate(problem, studentId)
                    .orElseGet(() -> summaryRepository.save(AwaySummary.create(problem, studentId)));
        });
    }
}

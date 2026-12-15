package com.autota.server.domain.problem.service;

import com.autota.server.domain.assignment.dto.AssignmentInfo;
import com.autota.server.domain.assignment.service.AssignmentQueryService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.AwayEventsResponse;
import com.autota.server.domain.problem.entity.AwayEvent;
import com.autota.server.domain.problem.entity.AwayEventType;
import com.autota.server.domain.problem.entity.AwaySummary;
import com.autota.server.domain.problem.entity.Problem;
import com.autota.server.domain.problem.repository.AwayEventRepository;
import com.autota.server.domain.problem.repository.AwaySummaryRepository;
import com.autota.server.domain.problem.repository.ProblemRepository;
import com.autota.server.domain.user.dto.UserSummary;
import com.autota.server.domain.user.service.UserService;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 화면 이탈 기록(PROC-08·06). 기록은 제출에 묶지 않고 학생·문제 기준으로 쌓는다. */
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
    private final UserService userService;

    /** 이탈·복귀 한 건을 받는다. 저장하지 않는 경우에도 그냥 끝낸다(저장 여부를 학생에게 알리지 않는다). */
    @Transactional
    public void record(Long problemId, AwayEventType type, AuthUser student) {
        Problem problem = problemRepository.findById(problemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROBLEM_NOT_FOUND));
        AssignmentInfo assignment = assignmentQueryService.getInfo(problem.getAssignmentId());
        courseService.checkAccess(assignment.courseId(), student); // 참여하지 않은 수업이면 COURSE-004
        // 전체화면 필수나 과정 기록 수집을 켠 과제에서, 마감 전에만 남긴다. 마감 경계는 제출과 같다(dueAt과 같은 시각까지).
        // 여기서는 잠금·쓰기 없이 걸러 내기만 하고, 마감은 잠근 뒤 저장할 시각으로 다시 본다.
        if (!(assignment.fullscreenRequired() || assignment.activityLogged())
                || LocalDateTime.now(SEOUL).isAfter(assignment.dueAt())) {
            return;
        }
        AwaySummary summary = lockSummary(problem, student.id());
        Instant now = Instant.now(); // 잠근 뒤에 잰다. 겹쳐 들어온 기록도 저장 순서대로 시각이 선다.
        // 잠금을 기다리다 마감을 넘긴 기록을 거른다. 마감 판정과 저장되는 시각이 같아야 한다.
        if (LocalDateTime.ofInstant(now, SEOUL).isAfter(assignment.dueAt())) {
            return;
        }
        AwayEvent last = eventRepository.findFirstByProblemAndStudentIdOrderByIdDesc(problem, student.id()).orElse(null);
        boolean awayOpen = last != null && last.getType() != AwayEventType.RETURN;
        if (type == AwayEventType.RETURN) {
            // 복귀는 열려 있는 이탈을 닫을 때만 남긴다. 짝이 없는 복귀(연속 복귀, 100번째 이탈이 닫힌 뒤 상한에 걸려 버린 이탈의 복귀)는
            // 쓸 곳이 없다. 100번째 이탈이 열린 채로 버린 이탈이 오면, 그 뒤의 복귀는 100번째 이탈을 닫으므로 남긴다.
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

    /** 문제의 기록을 학생별로 묶어 학번순으로 돌려준다. studentId를 주면 그 학생 것만. 기록이 없는 학생은 결과에 없다. */
    @Transactional(readOnly = true)
    public List<AwayEventsResponse> getAwayEvents(Long problemId, Long studentId, AuthUser professor) {
        Problem problem = problemRepository.findById(problemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROBLEM_NOT_FOUND));
        // 남의 수업이면 COURSE-004
        courseService.checkAccess(assignmentQueryService.getInfo(problem.getAssignmentId()).courseId(), professor);
        List<AwayEvent> events = studentId == null
                ? eventRepository.findByProblemOrderById(problem)
                : eventRepository.findByProblemAndStudentIdOrderById(problem, studentId);
        Map<Long, List<AwayEvent>> byStudent = events.stream().collect(Collectors.groupingBy(AwayEvent::getStudentId));
        Map<Long, Instant> lastAwayAt = summaryRepository.findByProblem(problem).stream()
                .filter(s -> s.getLastAwayAt() != null)
                .collect(Collectors.toMap(AwaySummary::getStudentId, AwaySummary::getLastAwayAt));
        return userService.findSummaries(byStudent.keySet()).stream() // 학번순
                .map(student -> toResponse(student, byStudent.get(student.id()), lastAwayAt.get(student.id())))
                .toList();
    }

    private static AwayEventsResponse toResponse(UserSummary student, List<AwayEvent> events, Instant lastAwayAt) {
        int awayCount = 0;
        int openAwayCount = 0;
        long awayMs = 0;
        for (int i = 0; i < events.size(); i++) {
            if (events.get(i).getType() == AwayEventType.RETURN) {
                continue;
            }
            awayCount++;
            // 이탈의 길이는 바로 다음 기록이 복귀일 때만 안다. 복귀 없이 다음 이탈이 오거나 기록이 끝나면 열린 이탈이다.
            if (i + 1 < events.size() && events.get(i + 1).getType() == AwayEventType.RETURN) {
                awayMs += Duration.between(events.get(i).getOccurredAt(), events.get(i + 1).getOccurredAt()).toMillis();
            } else {
                openAwayCount++;
            }
        }
        return new AwayEventsResponse(student.id(), student.name(), student.studentNo(),
                awayCount, awayMs, openAwayCount, awayCount >= MAX_AWAYS,
                lastAwayAt == null ? null : LocalDateTime.ofInstant(lastAwayAt, SEOUL),
                events.stream()
                        .map(e -> new AwayEventsResponse.Event(e.getType(), LocalDateTime.ofInstant(e.getOccurredAt(), SEOUL)))
                        .toList());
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

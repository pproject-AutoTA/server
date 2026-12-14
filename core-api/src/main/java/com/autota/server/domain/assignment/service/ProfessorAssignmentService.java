package com.autota.server.domain.assignment.service;

import com.autota.server.domain.assignment.dto.ProfessorAssignmentRequest;
import com.autota.server.domain.assignment.dto.ProfessorAssignmentResponse;
import com.autota.server.domain.assignment.dto.ScoreReleaseRequest;
import com.autota.server.domain.assignment.dto.ScoreReleaseResponse;
import com.autota.server.domain.assignment.entity.Assignment;
import com.autota.server.domain.assignment.repository.AssignmentRepository;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

@Service
@RequiredArgsConstructor
public class ProfessorAssignmentService {
    /** 요청·응답 시각은 Asia/Seoul 기준(명세). DB에는 Instant로 저장한다. */
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final AssignmentRepository assignmentRepository;
    private final CourseService courseService;

    @Transactional
    public ProfessorAssignmentResponse createAssignment(ProfessorAssignmentRequest request, Long courseId, AuthUser professor) {
        courseService.checkAccess(courseId, professor); // 본인이 개설한 수업만

        Assignment assignment = assignmentRepository.save(
                Assignment.create(
                        courseId,
                        request.title(),
                        request.dueAt().atZone(SEOUL).toInstant(),
                        Boolean.TRUE.equals(request.fullscreenRequired()),
                        Boolean.TRUE.equals(request.pasteBlocked()),
                        Boolean.TRUE.equals(request.activityLogged())
                )
        );

        ProfessorAssignmentResponse professorAssignmentResponse = new ProfessorAssignmentResponse(
                assignment.getId(),
                assignment.getCourseId(),
                assignment.getTitle(),
                LocalDateTime.ofInstant(assignment.getDueAt(), SEOUL),
                assignment.isFullscreenRequired(),
                assignment.isPasteBlocked(),
                assignment.isActivityLogged(),
                0 // 새 과제라 문제는 아직 없다
        );

        return professorAssignmentResponse;
    }

    /**
     * 점수 공개(RES-05). 공개 시각만 저장한다. 학생에게는 그 시각부터 성적(조정했으면 조정 점수, 아니면 자동 점수)이 보이고,
     * 공개 뒤의 조정도 바로 반영된다.
     * 공개 시각이 되기 전에는 다시 불러 바꿀 수 있고, 공개된 뒤에는 바꿀 수 없다.
     */
    @Transactional
    public ScoreReleaseResponse releaseScores(Long assignmentId, ScoreReleaseRequest request, AuthUser professor) {
        Assignment assignment = assignmentRepository.findForUpdateById(assignmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        courseService.checkAccess(assignment.getCourseId(), professor); // 본인이 개설한 수업만
        Instant now = Instant.now();
        Instant releaseAt = request == null || request.releaseAt() == null
                ? now : request.releaseAt().atZone(SEOUL).toInstant();
        // 마감 전에는 재제출로 성적 대상 제출이 바뀔 수 있어 마감 뒤의 시각만 받는다. 바로 공개도 마감 뒤에만 된다.
        if (assignment.isScoreReleased(now) || !releaseAt.isAfter(assignment.getDueAt())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        assignment.releaseScoresAt(releaseAt);
        return new ScoreReleaseResponse(assignment.getId(), LocalDateTime.ofInstant(releaseAt, SEOUL));
    }
}

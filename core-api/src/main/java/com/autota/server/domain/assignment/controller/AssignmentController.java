package com.autota.server.domain.assignment.controller;

import com.autota.server.domain.assignment.dto.AssignmentResponse;
import com.autota.server.domain.assignment.service.AssignmentService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "과제")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AssignmentController {
    private final AssignmentService assignmentService;

    /** 수업의 과제와 문제 목록. 참여했거나 개설한 수업만 볼 수 있다. */
    @ApiException({ErrorCode.COURSE_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @GetMapping("/courses/{courseId}/assignments")
    public ApiResponse<List<AssignmentResponse>> getAssignments(@AuthenticationPrincipal AuthUser authUser,
                                                                @PathVariable Long courseId) {
        return ApiResponse.ok(assignmentService.getAssignments(courseId, authUser));
    }
}

package com.autota.server.domain.assignment.controller;

import com.autota.server.domain.assignment.dto.ProfessorAssignmentRequest;
import com.autota.server.domain.assignment.dto.ProfessorAssignmentResponse;
import com.autota.server.domain.assignment.service.ProfessorAssignmentService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import com.autota.server.global.swagger.ApiSuccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "과제")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ProfessorAssignmentController {
    private final ProfessorAssignmentService professorAssignmentService;

    /** 과제 등록. 본인이 개설한 수업에만 등록할 수 있다. */
    @ApiSuccess(HttpStatus.CREATED)
    @ApiException({ErrorCode.COURSE_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @PostMapping("/professor/courses/{courseId}/assignments")
    public ApiResponse<ProfessorAssignmentResponse> createAssignment(@AuthenticationPrincipal AuthUser authUser,
                                                                     @Valid @RequestBody ProfessorAssignmentRequest request,
                                                                     @PathVariable Long courseId) {
        return ApiResponse.created(
                professorAssignmentService.createAssignment(request, courseId, authUser)
        );
    }
}

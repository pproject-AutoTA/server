package com.autota.server.domain.assignment.controller;

import com.autota.server.domain.assignment.dto.ProfessorAssignmentRequest;
import com.autota.server.domain.assignment.dto.ProfessorAssignmentResponse;
import com.autota.server.domain.assignment.service.ProfessorAssignmentService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.global.common.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ProfessorAssignmentController {
    private final ProfessorAssignmentService professorAssignmentService;

    @PostMapping("/professor/courses/{courseId}/assignments")
    public ApiResponse<ProfessorAssignmentResponse> createAssignment(@AuthenticationPrincipal AuthUser authUser,
                                                                     @Valid @RequestBody ProfessorAssignmentRequest request,
                                                                     @PathVariable Long courseId) {
        return ApiResponse.created(
                professorAssignmentService.createAssignment(request, courseId, authUser)
        );
    }
}

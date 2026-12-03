package com.autota.server.domain.course.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.dto.ProfessorCourseRequest;
import com.autota.server.domain.course.dto.ProfessorCourseResponse;
import com.autota.server.domain.course.service.ProfessorCourseService;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.swagger.ApiSuccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "수업")
@RestController
@RequestMapping("/api/v1/professor")
@RequiredArgsConstructor
public class ProfessorCourseController {
    private final ProfessorCourseService professorCourseService;

    /** 수업 개설. 응답의 joinCode를 학생에게 알려 준다. */
    @ApiSuccess(HttpStatus.CREATED)
    @PostMapping("courses")
    // TODO(course): @ResponseStatus와 안 쓰게 되는 import를 지운다. 201은 ApiResponse.created()를 보고 ApiResponseStatusAdvice가 맞춘다.
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProfessorCourseResponse> createCourse(@AuthenticationPrincipal AuthUser authUser,
                                                             @Valid @RequestBody ProfessorCourseRequest request) {
        return ApiResponse.created(
                professorCourseService.createCourse(authUser.id(), request)
        );
    }
}

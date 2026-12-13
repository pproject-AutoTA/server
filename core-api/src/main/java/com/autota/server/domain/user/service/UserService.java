package com.autota.server.domain.user.service;

import com.autota.server.domain.user.dto.UserCredential;
import com.autota.server.domain.user.dto.UserSummary;
import com.autota.server.domain.user.entity.Role;
import com.autota.server.domain.user.entity.User;
import com.autota.server.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {
    private final UserRepository userRepository;

    /** 이메일은 입력값 그대로 조회한다. */
    public Optional<UserCredential> findCredentialByEmail(String email) {
        return userRepository.findByEmail(email).map(UserService::toCredential);
    }

    public Optional<String> findNameById(Long id) {
        return userRepository.findById(id).map(User::getName);
    }

    public Role findRoleById(Long id) {
        return userRepository.findRoleById(id);
    }

    /** 여러 사용자의 이름과 학번. 학번순(없으면 뒤)이고 같으면 id순이다. 없는 id는 결과에 없다. */
    public List<UserSummary> findSummaries(Collection<Long> ids) {
        return userRepository.findAllById(ids).stream()
                .sorted(Comparator.comparing(User::getStudentNo, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(User::getId))
                .map(u -> new UserSummary(u.getId(), u.getName(), u.getStudentNo()))
                .toList();
    }

    private static UserCredential toCredential(User user) {
        return new UserCredential(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                user.getStudentNo(),
                user.getPasswordHash()
        );
    }
}

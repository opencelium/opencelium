/*
 * Copyright (C) 2020 becon GmbH
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 */

package com.becon.opencelium.backend.unit.database.mysql.service;

import com.becon.opencelium.backend.constant.ExceptionConstant;
import com.becon.opencelium.backend.database.mysql.entity.User;
import com.becon.opencelium.backend.database.mysql.entity.UserDetail;
import com.becon.opencelium.backend.database.mysql.entity.UserRole;
import com.becon.opencelium.backend.database.mysql.entity.WidgetSetting;
import com.becon.opencelium.backend.database.mysql.repository.PasswordResetTokenRepository;
import com.becon.opencelium.backend.database.mysql.repository.UserRepository;
import com.becon.opencelium.backend.database.mysql.repository.UserRoleRepository;
import com.becon.opencelium.backend.database.mysql.service.SessionServiceImpl;
import com.becon.opencelium.backend.database.mysql.service.UserDetailServiceImpl;
import com.becon.opencelium.backend.database.mysql.service.UserServiceImpl;
import com.becon.opencelium.backend.database.mysql.service.WidgetSettingServiceImp;
import com.becon.opencelium.backend.enums.AuthMethod;
import com.becon.opencelium.backend.exception.GeneralServiceException;
import com.becon.opencelium.backend.exception.UserNotFoundException;
import com.becon.opencelium.backend.resource.request.UserRequestResource;
import com.becon.opencelium.backend.resource.user.UserDetailResource;
import com.becon.opencelium.backend.resource.user.UserResource;
import com.becon.opencelium.backend.resource.user.UserRoleResource;
import com.becon.opencelium.backend.resource.user.WidgetSettingResource;
import com.becon.opencelium.backend.storage.StorageService;
import com.becon.opencelium.backend.testutil.fixture.UserFixture;
import com.becon.opencelium.backend.testutil.fixture.UserRoleFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link UserServiceImpl} — pure logic, repository passthroughs,
 * request/resource mapping, and the heavy {@code requestToEntity} branching.
 *
 * Security-context-dependent behaviour ({@code getCurrentUser},
 * {@code changePassword}) lives in {@code UserServiceImplSecurityContextTest}
 * so the {@code SecurityContextHolder} lifecycle is isolated from the rest of
 * the suite.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceImplTest {

    @Mock
    BCryptPasswordEncoder bCryptPasswordEncoder;

    @Mock
    UserRepository userRepository;

    @Mock
    UserRoleRepository userRoleRepository;

    @Mock
    UserDetailServiceImpl detailService;

    @Mock
    SessionServiceImpl sessionService;

    @Mock
    WidgetSettingServiceImp widgetSettingServiceImp;

    @Mock
    StorageService storageService;

    @Mock
    PasswordResetTokenRepository passwordResetTokenRepository;

    @InjectMocks
    UserServiceImpl userService;

    // ── findByEmail / findByUsername / findById / getById ─────────────────────

    @Test
    void findByEmailReturnsUserWhenExists() {
        User user = UserFixture.anEmptyUser();
        user.setEmail("a@b.com");
        when(userRepository.findByEmail("a@b.com")).thenReturn(Optional.of(user));

        Optional<User> result = userService.findByEmail("a@b.com");

        assertThat(result).contains(user);
        verify(userRepository).findByEmail("a@b.com");
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void findByUsernameReturnsUserWhenExists() {
        User user = UserFixture.anEmptyUser();
        user.setUsername("bob");
        when(userRepository.findByUsernameAndAuthMethod("bob", AuthMethod.LDAP))
                .thenReturn(Optional.of(user));

        Optional<User> result = userService.findByUsername("bob");

        assertThat(result).isPresent();
        assertThat(result.get().getUsername()).isEqualTo("bob");
        verify(userRepository).findByUsernameAndAuthMethod("bob", AuthMethod.LDAP);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void findByUsernameReturnsEmptyWhenNotExists() {
        when(userRepository.findByUsernameAndAuthMethod("missing", AuthMethod.LDAP))
                .thenReturn(Optional.empty());

        Optional<User> result = userService.findByUsername("missing");

        assertThat(result).isEmpty();
        verify(userRepository).findByUsernameAndAuthMethod("missing", AuthMethod.LDAP);
        verifyNoMoreInteractions(userRepository);
    }

    // ── findLocalAccount ──────────────────────────────────────────────────────

    @Test
    void findLocalAccountReturnsUserWhenEmailBelongsToBasicUserWithPassword() {
        User user = aLocalAccount("alice@example.com", "alice");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));

        Optional<User> result = userService.findLocalAccount("alice@example.com");

        assertThat(result).containsSame(user);
        verify(userRepository, never()).findByUsername(any());
    }

    @Test
    void findLocalAccountReturnsUserWhenUsernameBelongsToBasicUser() {
        User user = aLocalAccount("alice@example.com", "alice");
        when(userRepository.findByEmail("alice")).thenReturn(Optional.empty());
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));

        Optional<User> result = userService.findLocalAccount("alice");

        assertThat(result).containsSame(user);
    }

    @Test
    void findLocalAccountTrimsIdentifierWhenItHasSurroundingWhitespace() {
        User user = aLocalAccount("alice@example.com", "alice");
        when(userRepository.findByEmail("alice")).thenReturn(Optional.empty());
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));

        Optional<User> result = userService.findLocalAccount("  alice  ");

        assertThat(result).containsSame(user);
    }

    @Test
    void findLocalAccountReturnsEmptyWhenAccountIsLdap() {
        User user = aLocalAccount(null, "ldap-user");
        user.setAuthMethod(AuthMethod.LDAP);
        when(userRepository.findByEmail("ldap-user")).thenReturn(Optional.empty());
        when(userRepository.findByUsername("ldap-user")).thenReturn(Optional.of(user));

        Optional<User> result = userService.findLocalAccount("ldap-user");

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("findLocalAccount — a BASIC row without password is an LDAP user from before auth_method existed")
    void findLocalAccountReturnsEmptyWhenBasicUserHasNoPassword() {
        User user = aLocalAccount("legacy@example.com", null);
        user.setPassword(null);
        when(userRepository.findByEmail("legacy@example.com")).thenReturn(Optional.of(user));

        Optional<User> result = userService.findLocalAccount("legacy@example.com");

        assertThat(result).isEmpty();
    }

    @Test
    void findLocalAccountReturnsEmptyWhenIdentifierIsUnknown() {
        when(userRepository.findByEmail("nobody")).thenReturn(Optional.empty());
        when(userRepository.findByUsername("nobody")).thenReturn(Optional.empty());

        Optional<User> result = userService.findLocalAccount("nobody");

        assertThat(result).isEmpty();
    }

    @Test
    void findLocalAccountReturnsEmptyWhenIdentifierIsBlank() {
        Optional<User> result = userService.findLocalAccount("   ");

        assertThat(result).isEmpty();
        verifyNoInteractions(userRepository);
    }

    @Test
    void findLocalAccountReturnsEmptyWhenIdentifierIsNull() {
        Optional<User> result = userService.findLocalAccount(null);

        assertThat(result).isEmpty();
        verifyNoInteractions(userRepository);
    }

    @Test
    void findByIdReturnsUserWhenExists() {
        User user = UserFixture.anEmptyUser();
        user.setId(7);
        when(userRepository.findOneById(7)).thenReturn(Optional.of(user));

        Optional<User> result = userService.findById(7);

        assertThat(result).isPresent();
        assertThat(result.get().getId()).isEqualTo(7);
        verify(userRepository).findOneById(7);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void findByIdReturnsEmptyWhenNotExists() {
        when(userRepository.findOneById(999)).thenReturn(Optional.empty());

        Optional<User> result = userService.findById(999);

        assertThat(result).isEmpty();
        verify(userRepository).findOneById(999);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void findByIdNoLockReturnsUserWithoutLockingWhenExists() {
        User user = UserFixture.anEmptyUser();
        user.setId(7);
        when(userRepository.findById(7)).thenReturn(Optional.of(user));

        Optional<User> result = userService.findByIdNoLock(7);

        assertThat(result).isPresent();
        assertThat(result.get().getId()).isEqualTo(7);
        verify(userRepository).findById(7);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void getByIdReturnsUserWhenFound() {
        User user = UserFixture.anEmptyUser();
        user.setId(5);
        when(userRepository.findOneById(5)).thenReturn(Optional.of(user));

        User result = userService.getById(5);

        assertThat(result.getId()).isEqualTo(5);
        verify(userRepository).findOneById(5);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void getByIdThrowsRuntimeExceptionWhenUserNotFound() {
        when(userRepository.findOneById(123)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.getById(123))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("USER_NOT_FOUND");
    }

    // ── save ──────────────────────────────────────────────────────────────────

    @Test
    void saveReturnsSavedBasicUserWhenEmailIsValid() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("bob@example.com");

        User saved = UserFixture.anEmptyUser();
        saved.setId(10);
        saved.setEmail("bob@example.com");

        when(userRepository.existsByEmailAndIdNot("bob@example.com", 0)).thenReturn(false);
        when(userRepository.save(input)).thenReturn(saved);

        User result = userService.save(input);

        assertThat(result.getId()).isEqualTo(10);
        assertThat(result.getEmail()).isEqualTo("bob@example.com");
        verify(userRepository).existsByEmailAndIdNot("bob@example.com", 0);
        verify(userRepository).save(input);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void saveReturnsSavedBasicUserWhenEmailIsNullAndUsernameIsPresent() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail(null);
        input.setUsername("bob");

        when(userRepository.existsByUsernameAndIdNot("bob", 0)).thenReturn(false);
        when(userRepository.save(input)).thenReturn(input);

        User result = userService.save(input);

        assertThat(result.getEmail()).isNull();
        assertThat(result.getUsername()).isEqualTo("bob");
        verify(userRepository).existsByUsernameAndIdNot("bob", 0);
        verify(userRepository).save(input);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void saveStoresNullEmailWhenItIsBlank() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("   ");
        input.setUsername("bob");

        when(userRepository.existsByUsernameAndIdNot("bob", 0)).thenReturn(false);
        when(userRepository.save(input)).thenReturn(input);

        User result = userService.save(input);

        assertThat(result.getEmail()).isNull();
        verify(userRepository).existsByUsernameAndIdNot("bob", 0);
        verify(userRepository).save(input);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void saveTrimsEmailWhenItHasSurroundingWhitespace() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("  bob@example.com  ");

        when(userRepository.existsByEmailAndIdNot("bob@example.com", 0)).thenReturn(false);
        when(userRepository.save(input)).thenReturn(input);

        User result = userService.save(input);

        assertThat(result.getEmail()).isEqualTo("bob@example.com");
        verify(userRepository).existsByEmailAndIdNot("bob@example.com", 0);
        verify(userRepository).save(input);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void saveThrowsWhenBasicUserHasNeitherEmailNorUsername() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail(null);
        input.setUsername(null);

        assertThatThrownBy(() -> userService.save(input))
                .isInstanceOf(GeneralServiceException.class)
                .hasFieldOrPropertyWithValue("error", ExceptionConstant.EMAIL_OR_USERNAME_REQUIRED);

        verifyNoInteractions(userRepository);
    }

    @Test
    void saveThrowsWhenBasicUserEmailAndUsernameAreBlank() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("");
        input.setUsername("  ");

        assertThatThrownBy(() -> userService.save(input))
                .isInstanceOf(GeneralServiceException.class)
                .hasFieldOrPropertyWithValue("error", ExceptionConstant.EMAIL_OR_USERNAME_REQUIRED);

        verifyNoInteractions(userRepository);
    }

    @Test
    void saveThrowsWhenEmailIsTakenByAnotherUser() {
        User input = UserFixture.anEmptyUser();
        input.setId(7);
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("bob@example.com");

        when(userRepository.existsByEmailAndIdNot("bob@example.com", 7)).thenReturn(true);

        assertThatThrownBy(() -> userService.save(input))
                .isInstanceOf(GeneralServiceException.class)
                .hasFieldOrPropertyWithValue("error", ExceptionConstant.EMAIL_ALREADY_EXIST);

        verify(userRepository).existsByEmailAndIdNot("bob@example.com", 7);
        verify(userRepository, never()).save(any());
    }

    @Test
    void saveThrowsWhenBasicUserEmailIsInvalid() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("not-an-email");

        assertThatThrownBy(() -> userService.save(input))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid email is supplied");

        verifyNoInteractions(userRepository);
    }

    @Test
    void saveReturnsSavedLdapUserWhenEmailIsValid() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.LDAP);
        input.setUsername("ldap-user@example.com");
        input.setEmail("ldap-user@example.com");

        User saved = UserFixture.anEmptyUser();
        saved.setId(17);
        saved.setUsername("ldap-user@example.com");
        saved.setEmail("ldap-user@example.com");

        when(userRepository.existsByUsernameAndIdNot("ldap-user@example.com", 0)).thenReturn(false);
        when(userRepository.existsByEmailAndIdNot("ldap-user@example.com", 0)).thenReturn(false);
        when(userRepository.save(input)).thenReturn(saved);

        User result = userService.save(input);

        assertThat(result.getId()).isEqualTo(17);
        assertThat(result.getUsername()).isEqualTo("ldap-user@example.com");
        assertThat(result.getEmail()).isEqualTo("ldap-user@example.com");
        verify(userRepository).existsByUsernameAndIdNot("ldap-user@example.com", 0);
        verify(userRepository).existsByEmailAndIdNot("ldap-user@example.com", 0);
        verify(userRepository).save(input);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void saveReturnsSavedLdapUserWhenEmailIsNull() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.LDAP);
        input.setUsername("ldap-user");
        input.setEmail(null);

        User saved = UserFixture.anEmptyUser();
        saved.setId(17);
        saved.setUsername("ldap-user");

        when(userRepository.existsByUsernameAndIdNot("ldap-user", 0)).thenReturn(false);
        when(userRepository.save(input)).thenReturn(saved);

        User result = userService.save(input);

        assertThat(result.getId()).isEqualTo(17);
        assertThat(result.getUsername()).isEqualTo("ldap-user");
        assertThat(result.getEmail()).isNull();
        verify(userRepository).existsByUsernameAndIdNot("ldap-user", 0);
        verify(userRepository).save(input);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void saveThrowsWhenLdapUserEmailIsInvalid() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.LDAP);
        input.setEmail("not-an-email");

        assertThatThrownBy(() -> userService.save(input))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid email is supplied");

        verifyNoInteractions(userRepository);
    }

    @Test
    void saveTrimsUsernameWhenItHasSurroundingWhitespace() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("bob@example.com");
        input.setUsername("  bob  ");

        when(userRepository.existsByUsernameAndIdNot("bob", 0)).thenReturn(false);
        when(userRepository.existsByEmailAndIdNot("bob@example.com", 0)).thenReturn(false);
        when(userRepository.save(input)).thenReturn(input);

        User result = userService.save(input);

        assertThat(result.getUsername()).isEqualTo("bob");
        verify(userRepository).existsByUsernameAndIdNot("bob", 0);
        verify(userRepository).existsByEmailAndIdNot("bob@example.com", 0);
        verify(userRepository).save(input);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void saveStoresNullUsernameWhenItIsBlank() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("bob@example.com");
        input.setUsername("   ");

        when(userRepository.existsByEmailAndIdNot("bob@example.com", 0)).thenReturn(false);
        when(userRepository.save(input)).thenReturn(input);

        User result = userService.save(input);

        assertThat(result.getUsername()).isNull();
        verify(userRepository).existsByEmailAndIdNot("bob@example.com", 0);
        verify(userRepository).save(input);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void saveThrowsWhenBasicUserUsernameContainsAtSign() {
        User input = UserFixture.anEmptyUser();
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("bob@example.com");
        input.setUsername("bob@example.com");

        assertThatThrownBy(() -> userService.save(input))
                .isInstanceOf(GeneralServiceException.class)
                .hasFieldOrPropertyWithValue("error", ExceptionConstant.USERNAME_INVALID);

        verifyNoInteractions(userRepository);
    }

    @Test
    void saveThrowsWhenUsernameIsTakenByAnotherUser() {
        User input = UserFixture.anEmptyUser();
        input.setId(7);
        input.setAuthMethod(AuthMethod.BASIC);
        input.setEmail("bob@example.com");
        input.setUsername("bob");

        when(userRepository.existsByUsernameAndIdNot("bob", 7)).thenReturn(true);

        assertThatThrownBy(() -> userService.save(input))
                .isInstanceOf(GeneralServiceException.class)
                .hasFieldOrPropertyWithValue("error", ExceptionConstant.USERNAME_ALREADY_EXIST);

        verify(userRepository).existsByUsernameAndIdNot("bob", 7);
        verify(userRepository, never()).save(any());
    }

    // ── existsByEmail / existsByUsername / existsById / deleteById / findAll ──

    @Test
    void findByOidcIdentityReturnsTheAccountLinkedToTheIdentity() {
        User linked = new User();
        when(userRepository.findByOidcIssuerAndOidcSubject("https://idp.example.com", "subject-1"))
                .thenReturn(Optional.of(linked));

        Optional<User> result = userService.findByOidcIdentity("https://idp.example.com", "subject-1");

        assertThat(result).contains(linked);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void existsByEmailReturnsTrueWhenRepositoryReportsExists() {
        when(userRepository.existsByEmail("a@b.com")).thenReturn(true);

        boolean result = userService.existsByEmail("a@b.com");

        assertThat(result).isTrue();
        verify(userRepository).existsByEmail("a@b.com");
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void existsByUsernameReturnsTrueWhenRepositoryReportsExists() {
        when(userRepository.existsByUsername("bob")).thenReturn(true);

        boolean result = userService.existsByUsername("bob");

        assertThat(result).isTrue();
        verify(userRepository).existsByUsername("bob");
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void existsByIdReturnsTrueWhenRepositoryReportsExists() {
        when(userRepository.existsById(42)).thenReturn(true);

        boolean result = userService.existsById(42);

        assertThat(result).isTrue();
        verify(userRepository).existsById(42);
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void deleteByIdDeletesPasswordResetTokensBeforeUserWhenCalled() {
        userService.deleteById(13);

        // The tokens reference the user row, so they must be gone before it is deleted.
        InOrder order = inOrder(passwordResetTokenRepository, userRepository);
        order.verify(passwordResetTokenRepository).deleteAllByUserId(13);
        order.verify(userRepository).deleteOneById(13);
        verifyNoMoreInteractions(userRepository, passwordResetTokenRepository);
    }

    @Test
    void findAllReturnsAllUsersWhenRepositoryHasEntries() {
        User one = UserFixture.anEmptyUser();
        one.setId(1);
        User two = UserFixture.anEmptyUser();
        two.setId(2);
        when(userRepository.findAll()).thenReturn(List.of(one, two));

        List<User> result = userService.findAll();

        assertThat(result).containsExactly(one, two);
        verify(userRepository).findAll();
        verifyNoMoreInteractions(userRepository);
    }

    // ── encodePassword / toResource / toEntity ────────────────────────────────

    @Test
    void encodePasswordReturnsEncoderOutputWhenCalled() {
        when(bCryptPasswordEncoder.encode("rawPw")).thenReturn("$2a$encoded");

        String result = userService.encodePassword("rawPw");

        assertThat(result).isEqualTo("$2a$encoded");
        verify(bCryptPasswordEncoder).encode("rawPw");
        verifyNoMoreInteractions(bCryptPasswordEncoder);
    }

    @Test
    void toResourceReturnsResourceWhenEntityProvided() {
        UserDetail detail = new UserDetail();
        detail.setTutorial(false);

        User user = UserFixture.anEmptyUser();
        user.setId(11);
        user.setEmail("c@d.com");
        user.setUsername("carla");
        user.setUserRole(UserRoleFixture.aStandardUserRole());
        user.setUserDetail(detail);

        UserResource result = userService.toResource(user);

        assertThat(result.getUserId()).isEqualTo(11);
        assertThat(result.getEmail()).isEqualTo("c@d.com");
        assertThat(result.getUsername()).isEqualTo("carla");
    }

    @Test
    void toEntityMapsWidgetSettingsWhenResourceHasSettings() {
        WidgetSettingResource wsr1 = new WidgetSettingResource();
        wsr1.setWidgetId(101);
        WidgetSettingResource wsr2 = new WidgetSettingResource();
        wsr2.setWidgetId(102);

        WidgetSetting ws1 = new WidgetSetting();
        WidgetSetting ws2 = new WidgetSetting();

        UserResource resource = new UserResource();
        resource.setUserId(5);
        resource.setEmail("c@d.com");
        resource.setUsername("carla");
        resource.setUserDetail(new UserDetailResource());
        resource.setUserGroup(new UserRoleResource(7));
        resource.setWidgetSettings(List.of(wsr1, wsr2));

        when(widgetSettingServiceImp.toEntity(wsr1, 5)).thenReturn(ws1);
        when(widgetSettingServiceImp.toEntity(wsr2, 5)).thenReturn(ws2);

        User result = userService.toEntity(resource);

        assertThat(result.getId()).isEqualTo(5);
        assertThat(result.getEmail()).isEqualTo("c@d.com");
        assertThat(result.getUsername()).isEqualTo("carla");
        assertThat(result.getWidgetSettings()).containsExactly(ws1, ws2);
        verify(widgetSettingServiceImp).toEntity(wsr1, 5);
        verify(widgetSettingServiceImp).toEntity(wsr2, 5);
        verifyNoMoreInteractions(widgetSettingServiceImp);
    }

    // ── requestToEntity ───────────────────────────────────────────────────────

    @Test
    void requestToEntityCreatesNewUserWhenUserDoesNotExist() {
        UserRequestResource request = aRequestResource(0, "alice@example.com", "rawPw", 7);
        UserDetail mappedDetail = new UserDetail();
        UserRole role = UserRoleFixture.aStandardUserRole();

        when(userRepository.findById(0)).thenReturn(Optional.empty());
        when(userRoleRepository.findById(7)).thenReturn(Optional.of(role));
        when(bCryptPasswordEncoder.encode("rawPw")).thenReturn("$2a$enc");
        when(detailService.toEntity(any(UserDetailResource.class))).thenReturn(mappedDetail);
        when(sessionService.findByUserId(0)).thenReturn(Optional.empty());

        User result = userService.requestToEntity(request);

        assertThat(result.getId()).isEqualTo(0);
        assertThat(result.getEmail()).isEqualTo("alice@example.com");
        assertThat(result.getPassword()).isEqualTo("$2a$enc");
        assertThat(result.getUserRole()).isSameAs(role);
        assertThat(result.getSession()).isNull();
        assertThat(result.getUserDetail()).isSameAs(mappedDetail);
        assertThat(mappedDetail.getUser()).isSameAs(result);
        assertThat(mappedDetail.getId()).isEqualTo(0);
        verify(bCryptPasswordEncoder).encode("rawPw");
    }

    @Test
    void requestToEntityReEncodesPasswordWhenUserExistsAndPasswordProvided() {
        UserRequestResource request = aRequestResource(5, "alice@example.com", "newPw", 7);

        User userDb = UserFixture.anEmptyUser();
        userDb.setId(5);
        userDb.setPassword("$2a$old");
        userDb.setAuthMethod(AuthMethod.LDAP);
        userDb.setUsername("alice");
        userDb.setTotpProcessCompleted(true);
        userDb.setTotpSecretKey("secret-key");
        UserDetail dbDetail = new UserDetail();
        dbDetail.setProfilePicture("pic.png");
        userDb.setUserDetail(dbDetail);

        UserDetail mappedDetail = new UserDetail();
        UserRole role = UserRoleFixture.aStandardUserRole();

        when(userRepository.findById(5)).thenReturn(Optional.of(userDb));
        when(userRoleRepository.findById(7)).thenReturn(Optional.of(role));
        when(bCryptPasswordEncoder.encode("newPw")).thenReturn("$2a$new");
        when(detailService.toEntity(any(UserDetailResource.class))).thenReturn(mappedDetail);
        when(sessionService.findByUserId(5)).thenReturn(Optional.empty());

        User result = userService.requestToEntity(request);

        assertThat(result.getPassword()).isEqualTo("$2a$new");
        assertThat(result.getAuthMethod()).isEqualTo(AuthMethod.LDAP);
        assertThat(result.isTotpProcessCompleted()).isTrue();
        assertThat(result.getTotpSecretKey()).isEqualTo("secret-key");
        assertThat(result.getUsername()).isEqualTo("alice");
        assertThat(request.getUserDetail().getProfilePicture()).isEqualTo("pic.png");
        verify(bCryptPasswordEncoder).encode("newPw");
    }

    @Test
    void requestToEntityKeepsExistingPasswordWhenUserExistsAndPasswordOmitted() {
        UserRequestResource request = aRequestResource(5, "alice@example.com", "", 7);

        User userDb = UserFixture.anEmptyUser();
        userDb.setId(5);
        userDb.setPassword("$2a$old");
        userDb.setAuthMethod(AuthMethod.BASIC);
        userDb.setUsername("alice");
        UserDetail dbDetail = new UserDetail();
        dbDetail.setProfilePicture("pic.png");
        userDb.setUserDetail(dbDetail);

        UserRole role = UserRoleFixture.aStandardUserRole();
        UserDetail mappedDetail = new UserDetail();

        when(userRepository.findById(5)).thenReturn(Optional.of(userDb));
        when(userRoleRepository.findById(7)).thenReturn(Optional.of(role));
        when(detailService.toEntity(any(UserDetailResource.class))).thenReturn(mappedDetail);
        when(sessionService.findByUserId(5)).thenReturn(Optional.empty());

        User result = userService.requestToEntity(request);

        assertThat(result.getPassword()).isEqualTo("$2a$old");
        assertThat(request.getUserDetail().getProfilePicture()).isEqualTo("pic.png");
        verifyNoInteractions(bCryptPasswordEncoder);
    }

    @Test
    void requestToEntityThrowsWhenNewUserAndPasswordIsNull() {
        UserRequestResource request = aRequestResource(0, "alice@example.com", null, 7);

        assertThatThrownBy(() -> userService.requestToEntity(request))
                .isInstanceOf(RuntimeException.class)
                .hasMessage(ExceptionConstant.PASSWORD_IS_NULL);

        verifyNoInteractions(bCryptPasswordEncoder);
        verify(detailService, never()).toEntity(any());
        verify(sessionService, never()).findByUserId(anyInt());
    }

    @Test
    void requestToEntityThrowsWhenNewUserAndPasswordIsEmpty() {
        UserRequestResource request = aRequestResource(0, "alice@example.com", "", 7);

        assertThatThrownBy(() -> userService.requestToEntity(request))
                .isInstanceOf(RuntimeException.class)
                .hasMessage(ExceptionConstant.PASSWORD_IS_NULL);

        verifyNoInteractions(bCryptPasswordEncoder);
        verify(detailService, never()).toEntity(any());
        verify(sessionService, never()).findByUserId(anyInt());
    }

    // ── deleteProfilePicture ──────────────────────────────────────────────────

    @Test
    void deleteProfilePictureClearsColumnAndDeletesFileWhenPictureExists() {
        User user = UserFixture.anEmptyUser();
        UserDetail detail = new UserDetail();
        detail.setProfilePicture("7c09171b.png");
        user.setUserDetail(detail);
        when(userRepository.findOneById(5)).thenReturn(Optional.of(user));

        userService.deleteProfilePicture(5);

        assertThat(detail.getProfilePicture()).isNull();
        verify(detailService).save(detail);
        verify(storageService).delete("7c09171b.png");
    }

    @Test
    void deleteProfilePictureDoesNothingWhenUserHasNoPicture() {
        User user = UserFixture.anEmptyUser();
        user.setUserDetail(new UserDetail());
        when(userRepository.findOneById(5)).thenReturn(Optional.of(user));

        userService.deleteProfilePicture(5);

        verifyNoInteractions(detailService, storageService);
    }

    @Test
    void deleteProfilePictureDoesNothingWhenUserHasNoDetail() {
        User user = UserFixture.anEmptyUser();
        user.setUserDetail(null);
        when(userRepository.findOneById(5)).thenReturn(Optional.of(user));

        userService.deleteProfilePicture(5);

        verifyNoInteractions(detailService, storageService);
    }

    @Test
    void deleteProfilePictureThrowsWhenUserNotFound() {
        when(userRepository.findOneById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.deleteProfilePicture(99))
                .isInstanceOf(UserNotFoundException.class)
                .hasMessage(ExceptionConstant.USER_NOT_EXIST);

        verifyNoInteractions(detailService, storageService);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static UserRequestResource aRequestResource(int userId, String email, String password, int userGroup) {
        UserRequestResource r = new UserRequestResource();
        r.setUserId(userId);
        r.setEmail(email);
        r.setPassword(password);
        r.setUserGroup(userGroup);
        r.setUserDetail(new UserDetailResource());
        return r;
    }

    private static User aLocalAccount(String email, String username) {
        User user = UserFixture.anEmptyUser();
        user.setEmail(email);
        user.setUsername(username);
        user.setAuthMethod(AuthMethod.BASIC);
        user.setPassword("$2a$hash");
        return user;
    }
}

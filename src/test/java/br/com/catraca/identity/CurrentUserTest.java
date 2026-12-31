package br.com.catraca.identity;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Role;
import br.com.catraca.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

class CurrentUserTest {

    @Test
    void ofCopiaOsDadosDaConta() {
        CurrentUser user = CurrentUser.of(user(7L, "Organizador A", "organizador.a@catraca.test", Role.ORGANIZER));
        assertThat(user.id()).isEqualTo(7L);
        assertThat(user.name()).isEqualTo("Organizador A");
        assertThat(user.email()).isEqualTo("organizador.a@catraca.test");
        assertThat(user.role()).isEqualTo(Role.ORGANIZER);
        assertThat(user.isOrganizer()).isTrue();
        assertThat(user.isParticipant()).isFalse();
    }

    @Test
    void authoritiesComPrefixoRole() {
        assertThat(CurrentUser.of(user(1L, "A", "a@b.co", Role.ORGANIZER)).getAuthorities())
                .extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_ORGANIZER");
        CurrentUser participant = CurrentUser.of(user(2L, "P", "p@b.co", Role.PARTICIPANT));
        assertThat(participant.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_PARTICIPANT");
        assertThat(participant.isParticipant()).isTrue();
        assertThat(participant.isOrganizer()).isFalse();
    }

    @Test
    void usernameEOEmailEContaAtiva() {
        CurrentUser user = CurrentUser.of(user(1L, "A", "ana@exemplo.com", Role.PARTICIPANT));
        assertThat(user.getUsername()).isEqualTo("ana@exemplo.com");
        assertThat(user.isEnabled()).isTrue();
        assertThat(user.isAccountNonLocked()).isTrue();
        assertThat(user.isAccountNonExpired()).isTrue();
        assertThat(user.isCredentialsNonExpired()).isTrue();
    }

    @Test
    void eraseCredentialsApagaOHash() {
        CurrentUser user = CurrentUser.of(user(1L, "A", "a@b.co", Role.PARTICIPANT));
        assertThat(user.getPassword()).isEqualTo("$2a$10$hash");
        user.eraseCredentials();
        assertThat(user.getPassword()).isNull();
        assertThat(user.toString()).doesNotContain("$2a$");
    }

    @Test
    void igualdadePeloId() {
        CurrentUser a = CurrentUser.of(user(5L, "A", "a@b.co", Role.PARTICIPANT));
        CurrentUser sameId = CurrentUser.of(user(5L, "Outro nome", "x@b.co", Role.ORGANIZER));
        CurrentUser other = CurrentUser.of(user(6L, "A", "a@b.co", Role.PARTICIPANT));
        assertThat(a).isEqualTo(sameId).hasSameHashCodeAs(sameId).isNotEqualTo(other);
    }

    private static User user(Long id, String name, String email, Role role) {
        User user = User.create(name, email, "$2a$10$hash", role);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }
}

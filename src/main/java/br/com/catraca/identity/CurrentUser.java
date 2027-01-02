package br.com.catraca.identity;

import br.com.catraca.domain.Role;
import br.com.catraca.domain.User;
import java.io.Serial;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Usuário logado: principal do Spring Security. O mesmo objeto chega aos controllers
 * ({@code @AuthenticationPrincipal CurrentUser user}) e às views (atributo {@code currentUser}).
 */
public final class CurrentUser implements UserDetails, CredentialsContainer {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Long id;
    private final String name;
    private final String email;
    private final Role role;
    private String passwordHash;

    private CurrentUser(Long id, String name, String email, Role role, String passwordHash) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.email = Objects.requireNonNull(email, "email");
        this.role = Objects.requireNonNull(role, "role");
        this.passwordHash = passwordHash;
    }

    public static CurrentUser of(User user) {
        return new CurrentUser(user.getId(), user.getName(), user.getEmail(), user.getRole(), user.getPasswordHash());
    }

    public Long id() {
        return id;
    }

    public String name() {
        return name;
    }

    /** Normalizado (minúsculas, sem espaços nas pontas). */
    public String email() {
        return email;
    }

    public Role role() {
        return role;
    }

    public boolean isOrganizer() {
        return role == Role.ORGANIZER;
    }

    public boolean isParticipant() {
        return role == Role.PARTICIPANT;
    }

    /** O e-mail. */
    @Override
    public String getUsername() {
        return email;
    }

    /** Hash BCrypt até eraseCredentials(); depois null. */
    @Override
    public String getPassword() {
        return passwordHash;
    }

    /** [ROLE_ORGANIZER] ou [ROLE_PARTICIPANT]. */
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public void eraseCredentials() {
        this.passwordHash = null;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof CurrentUser that && id.equals(that.id));
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return "CurrentUser[id=" + id + ", email=" + email + ", role=" + role + "]";
    }
}

package br.com.catraca.identity;

import br.com.catraca.domain.UserRepository;
import br.com.catraca.shared.Emails;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Busca a conta pelo e-mail normalizado (trim + minúsculas). */
@Service
public class CatracaUserDetailsService implements UserDetailsService {

    private final UserRepository users;

    public CatracaUserDetailsService(UserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        String email = Emails.normalize(username);
        return users.findByEmail(email)
                .map(CurrentUser::of)
                .orElseThrow(() -> new UsernameNotFoundException("Conta não encontrada"));
    }
}

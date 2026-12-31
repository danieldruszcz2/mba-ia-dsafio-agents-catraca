package br.com.catraca.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

/**
 * Depois de entrar: volta à página protegida que levou ao login, se houver;
 * senão, organizador → /organizador e participante → /.
 */
@Component
public class LoginSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    public static final String ORGANIZER_HOME = "/organizador";
    public static final String PARTICIPANT_HOME = "/";

    @Override
    protected String determineTargetUrl(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user && user.isOrganizer()) {
            return ORGANIZER_HOME;
        }
        return PARTICIPANT_HOME;
    }
}

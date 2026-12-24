package security;

import java.util.Set;

import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;
import jakarta.security.enterprise.SecurityContext;

/**
 * Demo interceptor that resolves the current user's roles from the
 * <b>Jakarta Security</b> caller identity instead of a hand-maintained session attribute.
 *
 * <h2>Why this class exists</h2>
 * <p>The library's {@link InMemoryAccessCheckInterceptor} reads roles from the
 * {@code "user_roles"} session attribute by default. That default is convenient for a
 * library that cannot assume any particular security stack, but in a real Jakarta EE
 * application the container already knows who the caller is and which roles they hold —
 * it established that identity when {@code CustomInMemoryIdentityStore} validated the
 * login. Copying those roles into a session attribute duplicates the source of truth and
 * can drift. This subclass overrides only {@link #getUserRoles()} to ask the platform
 * directly ({@code SecurityContext.getAllDeclaredCallerRoles()}), and inherits every access rule
 * (declared {@code allowedRoles}, programmatic {@code grantAccess}, fail-closed default)
 * from the parent unchanged.</p>
 *
 * <h2>Familiar analogy</h2>
 * <p>The default is like keeping a photocopy of someone's ID badge in a drawer and
 * checking the copy. This class instead scans the live badge at the door — there is one
 * authority (the building's access system, i.e. the container), and no stale copy to keep
 * in sync.</p>
 *
 * <h2>Place in the flow</h2>
 * <pre>
 *   login → CustomInMemoryIdentityStore.validate() → container records caller + roles
 *        → secured @DynTab / @AccessCheck method invoked
 *        → this.getUserRoles() asks SecurityContext.getAllDeclaredCallerRoles() for the live roles
 *        → inherited hasPermission() decides
 * </pre>
 *
 * <p><b>Wiring:</b> enabled in {@code WEB-INF/beans.xml} in place of the library class:</p>
 * <pre>{@code
 * <interceptors>
 *     <class>security.SecurityContextAccessCheckInterceptor</class>
 * </interceptors>
 * }</pre>
 *
 * @author svetozar.radojcin
 * @see InMemoryAccessCheckInterceptor
 */
@Interceptor
@AccessCheck
public class SecurityContextAccessCheckInterceptor extends InMemoryAccessCheckInterceptor {

    private static final long serialVersionUID = 1L;

    /** The container's own view of the caller, injected rather than looked up. */
    @Inject
    private SecurityContext securityContext;

    /**
     * Returns the caller's roles as the container knows them.
     *
     * <p>Jakarta Security 4.0 added {@link SecurityContext#getAllDeclaredCallerRoles()}, which
     * answers the whole question in one call. Before it, the only way was to <em>guess the role
     * universe</em> and test it one role at a time:</p>
     *
     * <pre>{@code
     * // what this method used to do
     * private static final Set<String> KNOWN_ROLES = Set.of("ADMIN", "USER");
     * for (String role : KNOWN_ROLES) {
     *     if (facesContext.getExternalContext().isUserInRole(role)) { roles.add(role); }
     * }
     * }</pre>
     *
     * <p>That list had to be kept in step with {@code <security-role>} in {@code web.xml} by hand.
     * Add a role there, forget this constant, and the new role is simply invisible — no error, no
     * warning, just a caller who quietly holds fewer roles than they really do. The container always
     * knew the answer; the code was asking the wrong question.</p>
     *
     * <p>It also no longer needs a {@code FacesContext}, so the same interceptor works on a REST
     * call or a timer, not only inside a JSF request. When there is no caller at all the container
     * returns an empty set, which combined with the inherited fail-closed default denies rather than
     * accidentally grants.</p>
     *
     * @return every role the current caller holds, or an empty set when there is no caller
     */
    @Override
    protected Set<String> getUserRoles() {
        if (securityContext == null) {
            return Set.of();
        }
        return securityContext.getAllDeclaredCallerRoles();
    }
}

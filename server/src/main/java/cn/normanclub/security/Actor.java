package cn.normanclub.security;

import java.util.Arrays;
import static cn.normanclub.common.ApiException.require;

public record Actor(String id, String name, String role, String playerId, String tokenHash, String audience,
                    boolean bearer, String clubId, boolean officialViewer) {
    public Actor(String id, String name, String role, String playerId, String tokenHash, String audience, boolean bearer, String clubId) {
        this(id,name,role,playerId,tokenHash,audience,bearer,clubId,false);
    }
    public static final String OFFICIAL = "official";
    // Reserved for individually provisioned accounts. A matching login credential is also required.
    public static boolean miniTestId(String id) { return id != null && id.startsWith("u_mt_"); }
    public boolean miniTest() { return !staff() && miniTestId(id); }
    public Actor(String id, String name, String role, String playerId, String tokenHash, String audience, boolean bearer) {
        this(id, name, role, playerId, tokenHash, audience, bearer, "user".equals(role) ? null : OFFICIAL);
    }
    public boolean staff() { return !role.equals("user"); }
    public boolean official() { return staff() && OFFICIAL.equals(clubId); }
    public static boolean officialAdmin(String clubId, String role, boolean officialViewer) {
        return OFFICIAL.equals(clubId) && ("admin".equals(role) || ("viewer".equals(role) && officialViewer));
    }
    public boolean officialAdmin() { return staff() && officialAdmin(clubId, role, officialViewer); }
    public void requireOfficialAdmin() { require(officialAdmin(),403,"此账号没有官方管理权限"); }
    public void requireOfficial() { require(official(),403,"仅官方后台可执行此操作"); }
    public void requireClub(String owner) { require(staff() && clubId != null && clubId.equals(owner),404,"记录不存在"); }
    public void roles(String... allowed) { require(Arrays.asList(allowed).contains(role), 403, "当前账号没有此操作权限"); }
    public void user() { require(!staff(), 403, "请使用用户账号操作"); }
}

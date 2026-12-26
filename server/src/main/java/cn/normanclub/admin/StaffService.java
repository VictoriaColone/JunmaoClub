package cn.normanclub.admin;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import cn.normanclub.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import cn.normanclub.auth.AuthMapper;
import cn.normanclub.business.AuditService;
import cn.normanclub.common.Inputs;
import cn.normanclub.security.*;
import static cn.normanclub.common.ApiException.require;
import static cn.normanclub.business.Rows.map;

@Service
public class StaffService {
    private static final String MANAGER_USERNAME="junmao_sm";
    static final String MANAGER_NAME="君茂超管";
    private static final String LEGACY_MANAGER_USERNAME="norman_app_manager";
    private final AuthMapper db;private final AdminMapper admin;private final AuditService audit;private final PasswordEncoder passwords;private final Clock clock;
    public StaffService(AuthMapper db,AdminMapper admin,AuditService audit,PasswordEncoder passwords,Clock clock){this.db=db;this.admin=admin;this.audit=audit;this.passwords=passwords;this.clock=clock;}
    public static void validatePassword(String password){require(password!=null&&password.length()>=8&&password.getBytes(StandardCharsets.UTF_8).length<=72,400,"密码至少 8 位且不能超过 72 字节");require(password.chars().anyMatch(Character::isLetter)&&password.chars().anyMatch(Character::isDigit),400,"密码需要同时包含字母与数字");}
    /** Initial provisioning only: never overwrites an existing account on restart. */
    @Transactional public void provisionManager(String hash){
        require(hash!=null&&hash.matches("\\$2[aby]\\$12\\$[./A-Za-z0-9]{53}"),400,"管理员初始化需要 BCrypt cost=12 哈希");
        AuthMapper.Staff existing=db.staffByUsername(MANAGER_USERNAME);
        // 旧环境须原地改名，启动时不另外创建一个有最高权限的账号。
        if(existing==null)existing=db.staffByUsername(LEGACY_MANAGER_USERNAME);
        if(existing!=null){
            require(Actor.OFFICIAL.equals(existing.clubId)&&"admin".equals(existing.role)&&!existing.disabled,409,"管理员账号状态不正确，请使用本机维护命令处理");
            return;
        }
        AuthMapper.Staff s=new AuthMapper.Staff();s.id=Crypto.id("s_");s.username=MANAGER_USERNAME;s.name=MANAGER_NAME;s.role="admin";s.passwordHash=hash;s.createdAt=clock.millis();s.lastTotpStep=-1;
        db.insertStaff(s);audit.record("本机初始化","创建平台管理员",s.id,"最高权限账号已初始化；未记录密码或哈希");
    }
    private static boolean protectedName(String username) {
        return MANAGER_USERNAME.equalsIgnoreCase(username)||LEGACY_MANAGER_USERNAME.equalsIgnoreCase(username);
    }

    private static boolean viewOnly(Inputs in) {
        String access=in.text("access",1,12);
        require(Set.of("view","operate").contains(access),400,"请选择可浏览或可操作");
        return access.equals("view");
    }

    @Transactional
    public Map<String,Object> create(Actor actor,Map<String,Object> body) {
        actor.requireOfficial();
        actor.roles("admin");
        Inputs in=new Inputs(body,"username","name","role","access","password");
        // A legacy viewer must never implicitly become an official administrator.
        require(in.has("role")!=in.has("access"),400,"请指定一种账号权限");
        boolean viewer=in.has("access") && viewOnly(in);
        String role=in.has("role")?in.text("role",1,24):viewer?"viewer":"admin";
        String username=in.text("username",3,64);
        require(!protectedName(username),400,"请更换登录名");
        require(admin.lockAdmins().contains(actor.id()),403,"管理权限已变更，请重新登录");
        return insert(username,in.text("name",2,60),role,in.secret("password",8,72),actor.name(),Actor.OFFICIAL,viewer);
    }

    @Transactional public Map<String,Object> bootstrap(String username,String name,String password) {
        require(db.adminCount()==0,409,"管理员已存在，请通过已有管理员创建员工");
        return insert(username,name,"admin",password,"本机初始化",Actor.OFFICIAL,false);
    }

    String createOwner(String clubId,Inputs in) {
        String username=in.text("username",3,64);
        require(!protectedName(username),400,"请更换登录名");
        return (String)insert(username,in.text("ownerName",2,60),"admin",in.secret("password",8,72),"俱乐部入驻",clubId,false).get("id");
    }

    private Map<String,Object> insert(String username,String name,String role,String password,String actor,String clubId,boolean officialViewer) {
        require(username.matches("[A-Za-z0-9_.-]{3,64}"),400,"账号格式不正确");
        require(Set.of("admin","customer_service","finance","viewer").contains(role),400,"员工角色不正确");
        validatePassword(password);
        AuthMapper.Staff s=new AuthMapper.Staff();
        s.id=Crypto.id("s_");
        s.clubId=clubId;
        s.disabled=!Actor.OFFICIAL.equals(clubId);
        s.username=username.toLowerCase(Locale.ROOT);
        s.name=name;
        s.role=role;
        s.officialViewer=officialViewer;
        s.passwordHash=passwords.encode(password);
        s.createdAt=clock.millis();
        s.lastTotpStep=-1;
        try {
            db.insertStaff(s);
        } catch (DuplicateKeyException duplicate) {
            throw new ApiException(409,"登录账号已被使用");
        }
        audit.record(actor,"创建员工",s.id,officialViewer?"官方管理员（可浏览）":"角色："+role);
        return view(s);
    }

    public List<Map<String,Object>> list(Actor actor,boolean adminsOnly) {
        actor.requireOfficialAdmin();
        // The existing employee API remains available to operators only.
        return db.staffList(adminsOnly||actor.officialViewer()).stream().map(this::view).toList();
    }

    private Map<String,Object> view(AuthMapper.Staff s) {
        var result=map("id",s.id,"username",s.username,"name",s.name,"role",s.role,"disabled",s.disabled,"mfaEnrolled",s.mfaEnrolled,"createdAt",s.createdAt);
        if (Actor.officialAdmin(s.clubId,s.role,s.officialViewer)) {
            result.put("access",s.officialViewer?"view":"operate");
            result.put("protectedAccount",protectedName(s.username));
        }
        return result;
    }

    @Transactional
    public Map<String,Object> change(Actor actor,String id,Map<String,Object> body) {
        actor.requireOfficial();
        actor.roles("admin");
        Inputs in=new Inputs(body,"disabled","access");
        require(in.has("access")!=in.has("disabled"),400,"一次只能调整权限或账号状态");
        // Serialize competing demotions, and recheck the operator after the lock wait.
        List<String> operators=admin.lockAdmins();
        require(operators.contains(actor.id()),403,"管理权限已变更，请重新登录");
        var s=db.lockStaff(Inputs.identifier(id));
        require(s!=null&&Actor.OFFICIAL.equals(s.clubId),404,"管理员不存在");
        boolean administrator=Actor.officialAdmin(s.clubId,s.role,s.officialViewer);
        require(administrator||in.has("disabled"),404,"管理员不存在");
        require(!actor.id().equals(s.id),400,"不能调整当前登录账号");
        require(!protectedName(s.username),403,"内置管理员受保护");
        boolean disabled=in.has("disabled")?in.bool("disabled"):s.disabled;
        boolean viewer=in.has("access")?viewOnly(in):s.officialViewer;
        if (s.disabled==disabled && viewer==s.officialViewer) return view(s);
        if (operators.contains(id) && (disabled||viewer))
            require(operators.size()>1,409,"至少保留一位可操作的官方管理员");
        s.disabled=disabled;
        s.officialViewer=viewer;
        if (administrator) s.role=viewer?"viewer":"admin";
        require(db.changeOfficialStaff(id,s.role,viewer,disabled,Crypto.id("wx_"))==1,409,"账号状态已变更，请刷新");
        db.revoke(id,"staff");
        db.clearChallenges(id);
        String action=in.has("disabled")?(disabled?"禁用管理员":"恢复管理员"):"修改管理员权限";
        if(!administrator)action=disabled?"停用员工":"启用员工";
        audit.record(actor.name(),action,id,(administrator?(viewer?"可浏览":"可操作"):s.role)+"，原会话已撤销");
        return view(s);
    }
    @Transactional public void resetLocally(String username,String password){validatePassword(password);AuthMapper.Staff s=db.staffByUsername(username);require(s!=null,404,"员工不存在");db.resetStaff(s.id,passwords.encode(password));db.revoke(s.id,"staff");db.clearChallenges(s.id);audit.record("本机维护","重置员工认证",s.id,"密码已重置，原会话全部撤销");}
}

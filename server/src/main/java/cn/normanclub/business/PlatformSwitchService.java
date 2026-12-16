package cn.normanclub.business;

import cn.normanclub.common.Inputs;
import cn.normanclub.security.Actor;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static cn.normanclub.common.ApiException.require;

@Service
public class PlatformSwitchService {
    public record State(boolean miniIosOrderingEnabled, int revision) {}

    @Mapper public interface Store {
        @Select("SELECT mini_ios_ordering_enabled,revision FROM platform_order_switches WHERE id=1")
        State current();

        @Update("""
            UPDATE platform_order_switches
            SET mini_ios_ordering_enabled=#{enabled}, revision=revision+1
            WHERE id=1 AND revision=#{expectedRevision}
            """)
        int change(boolean enabled, int expectedRevision);
    }

    private final Store store;
    private final AuditService audit;

    public PlatformSwitchService(Store store, AuditService audit) {
        this.store = store;
        this.audit = audit;
    }

    public boolean miniIosOrderingEnabled() {
        State state = store.current();
        return state != null && state.miniIosOrderingEnabled();
    }

    public State read(Actor actor) {
        actor.requireOfficial();
        actor.roles("admin");
        State state = store.current();
        require(state != null, 503, "平台开关暂不可用");
        return state;
    }

    @Transactional
    public State change(Actor actor, Map<String,Object> body) {
        actor.requireOfficial();
        actor.roles("admin");
        Inputs in = new Inputs(body, "miniIosOrderingEnabled", "expectedRevision");
        boolean enabled = in.bool("miniIosOrderingEnabled");
        int expected = in.integer("expectedRevision", 0, Integer.MAX_VALUE - 1);
        require(store.change(enabled, expected) == 1, 409, "开关已更新，请刷新后重试");
        audit.record(actor.name(), "变更小程序 iOS 下单开关", "miniIosOrderingEnabled", enabled ? "开启" : "关闭");
        return new State(enabled, expected + 1);
    }
}

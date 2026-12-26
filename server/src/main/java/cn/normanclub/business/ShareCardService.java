package cn.normanclub.business;

import cn.normanclub.common.ApiException;
import cn.normanclub.common.Inputs;
import cn.normanclub.common.ServiceText;
import cn.normanclub.security.Actor;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static cn.normanclub.common.ApiException.require;

@Service
public class ShareCardService {
    public record Card(String title, String imageUrl) {}
    public record Settings(String title, String imageUrl, int revision) {}
    public record Cover(byte[] coverImage) {}

    @Mapper public interface Store {
        @Select("SELECT title,image_url,revision FROM platform_share_card WHERE id=1")
        Settings current();

        @Select("SELECT cover_image FROM platform_share_card WHERE id=1 AND image_url=#{path}")
        Cover cover(String path);

        @Update("""
            <script>
            UPDATE platform_share_card SET title=#{title},revision=revision+1
            <if test="imageUrl != null">
              ,image_url=#{imageUrl},cover_image=#{cover,jdbcType=BLOB}
            </if>
            WHERE id=1 AND revision=#{expected}
            </script>
            """)
        int change(String title, String imageUrl, byte[] cover, int expected);
    }

    private final Store store;
    private final AuditService audit;

    public ShareCardService(Store store, AuditService audit) {
        this.store = store;
        this.audit = audit;
    }

    private Settings current() {
        Settings settings = store.current();
        require(settings != null, 503, "分享配置暂不可用");
        return settings;
    }

    public Card card() {
        Settings settings = current();
        return new Card(settings.title(), settings.imageUrl());
    }

    private static String coverPath(int version) {
        return "/v1/catalog/share/cover?v=" + version;
    }

    public byte[] cover(int version) {
        Cover image = store.cover(coverPath(version));
        require(image != null && image.coverImage() != null, 404, "分享封面不存在");
        return image.coverImage();
    }

    public Settings settings(Actor actor) {
        actor.requireOfficial();
        actor.roles("admin");
        return current();
    }

    @Transactional
    public Settings change(Actor actor, Map<String,Object> body) {
        actor.requireOfficial();
        actor.roles("admin");
        Inputs in = new Inputs(body, "title", "imageUrl", "cover", "expectedRevision");
        int expected = in.integer("expectedRevision", 0, Integer.MAX_VALUE - 1);
        String title = in.text("title", 1, 64).strip();
        require(!title.isBlank() && title.codePoints().noneMatch(Character::isISOControl), 400, "请输入单行分享标题");
        ServiceText.check(title);
        require(!in.has("cover") || !in.has("imageUrl"), 400, "请只选择一种封面来源");
        // Missing image fields preserve the current bytes and URL on title-only edits.
        String url = null;
        byte[] cover = null;
        if (in.has("cover")) {
            cover = BannerImage.decodeShare(in.text("cover", 1, 580_000));
            url = coverPath(expected + 1);
        } else if (in.has("imageUrl")) {
            url = in.text("imageUrl", 0, 2048);
            if (!url.isEmpty()) validateUrl(url);
        }
        require(store.change(title, url, cover, expected) == 1, 409, "分享配置已更新，请刷新后重试");
        audit.record(actor.name(), "修改小程序分享卡片", "share", "版本 " + (expected + 1));
        return current();
    }

    // A public link is passed to WeChat. The server never fetches the supplied URL.
    private static void validateUrl(String url) {
        try {
            URI uri = new URI(url);
            require("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getFragment() == null && uri.getPort() != 0 && uri.getPort() <= 65535,
                    400, "请输入不含账号信息或片段的 HTTPS 图片地址");
        } catch (URISyntaxException e) {
            throw new ApiException(400, "图片地址格式无效");
        }
    }
}

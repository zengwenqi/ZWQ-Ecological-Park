package com.agenthub.blog.service;

import com.agenthub.blog.entity.SitePage;
import com.agenthub.blog.mapper.SitePageMapper;
import java.time.LocalDateTime;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 功能页面内容维护：管理台编辑 Markdown，前台动态渲染。
 * 页面标识走白名单，避免任意 key 读写。
 */
@Service
public class SitePageService {

    /** 当前开放的页面：关于页 */
    public static final String PAGE_ABOUT = "about";
    private static final Set<String> PAGE_KEYS = Set.of(PAGE_ABOUT);

    private final SitePageMapper sitePageMapper;

    public SitePageService(SitePageMapper sitePageMapper) {
        this.sitePageMapper = sitePageMapper;
    }

    public boolean supports(String pageKey) {
        return pageKey != null && PAGE_KEYS.contains(pageKey);
    }

    /** 读取页面内容：未维护过时返回 null，由前端回退到内置文案 */
    public String contentOf(String pageKey) {
        if (!supports(pageKey)) {
            return null;
        }
        SitePage page = sitePageMapper.selectById(pageKey);
        return page == null ? null : page.getContentMd();
    }

    /** 保存页面内容：空白内容视为清空，前台回退默认文案 */
    public String save(String pageKey, String contentMd) {
        String content = contentMd == null ? "" : contentMd.trim();
        SitePage existing = sitePageMapper.selectById(pageKey);
        LocalDateTime now = LocalDateTime.now();
        if (existing == null) {
            SitePage page = new SitePage();
            page.setPageKey(pageKey);
            page.setContentMd(content);
            page.setUpdatedAt(now);
            sitePageMapper.insert(page);
        } else {
            existing.setContentMd(content);
            existing.setUpdatedAt(now);
            sitePageMapper.updateById(existing);
        }
        return content;
    }
}

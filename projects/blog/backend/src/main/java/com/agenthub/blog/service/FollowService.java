package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.dto.FollowState;
import com.agenthub.blog.dto.FollowView;
import com.agenthub.blog.entity.UserFollow;
import com.agenthub.blog.mapper.UserFollowMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 关注：唯一索引保证幂等，关注者为匿名访客时写 follower_visitor。
 */
@Service
public class FollowService {

    private final UserFollowMapper followMapper;

    public FollowService(UserFollowMapper followMapper) {
        this.followMapper = followMapper;
    }

    public List<FollowView> list(String visitorId) {
        String visitor = requireVisitor(visitorId);
        return followMapper.selectList(new LambdaQueryWrapper<UserFollow>()
                        .eq(UserFollow::getFollowerVisitor, visitor)
                        .orderByDesc(UserFollow::getCreatedAt))
                .stream()
                .map(row -> new FollowView(row.getFolloweeId(), row.getCreatedAt()))
                .toList();
    }

    public FollowState follow(long followeeId, String visitorId) {
        String visitor = requireVisitor(visitorId);
        requireFollowee(followeeId);
        if (countPair(visitor, followeeId) == 0) {
            UserFollow row = new UserFollow();
            row.setId(Ulid.generate());
            row.setFollowerVisitor(visitor);
            row.setFolloweeId(followeeId);
            row.setCreatedAt(LocalDateTime.now());
            try {
                followMapper.insert(row);
            } catch (DuplicateKeyException ignored) {
                // 并发重复提交，唯一索引兜底，按已关注处理
            }
        }
        return new FollowState(true, countFollowers(followeeId));
    }

    public FollowState unfollow(long followeeId, String visitorId) {
        String visitor = requireVisitor(visitorId);
        requireFollowee(followeeId);
        followMapper.delete(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerVisitor, visitor)
                .eq(UserFollow::getFolloweeId, followeeId));
        return new FollowState(false, countFollowers(followeeId));
    }

    private long countPair(String visitor, long followeeId) {
        return followMapper.selectCount(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerVisitor, visitor)
                .eq(UserFollow::getFolloweeId, followeeId));
    }

    private long countFollowers(long followeeId) {
        return followMapper.selectCount(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFolloweeId, followeeId));
    }

    private void requireFollowee(long followeeId) {
        if (followeeId <= 0) {
            throw new IllegalArgumentException("关注对象无效");
        }
    }

    private String requireVisitor(String visitorId) {
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) {
            throw new IllegalArgumentException("缺少有效的访客标识");
        }
        return visitorId;
    }
}

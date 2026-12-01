package com.agenthub.blog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 关注关系：登录用户写 follower_id，匿名访客写 follower_visitor。
 */
@TableName("user_follow")
public class UserFollow {

    @TableId(type = IdType.INPUT)
    private String id;
    private Long followerId;
    private String followerVisitor;
    private Long followeeId;
    private LocalDateTime createdAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Long getFollowerId() {
        return followerId;
    }

    public void setFollowerId(Long followerId) {
        this.followerId = followerId;
    }

    public String getFollowerVisitor() {
        return followerVisitor;
    }

    public void setFollowerVisitor(String followerVisitor) {
        this.followerVisitor = followerVisitor;
    }

    public Long getFolloweeId() {
        return followeeId;
    }

    public void setFolloweeId(Long followeeId) {
        this.followeeId = followeeId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}

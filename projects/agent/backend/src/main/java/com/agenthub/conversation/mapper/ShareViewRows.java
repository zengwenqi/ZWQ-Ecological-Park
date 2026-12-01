package com.agenthub.conversation.mapper;

/**
 * 分享访问统计的行模型，仅供 {@link ConversationShareViewMapper} 映射使用。
 */
public final class ShareViewRows {

    private ShareViewRows() {
    }

    /** 按自然日聚合：访问次数与独立访客数。 */
    public static class Daily {

        private String day;
        private Long views;
        private Long visitors;

        public String getDay() {
            return day;
        }

        public void setDay(String day) {
            this.day = day;
        }

        public Long getViews() {
            return views;
        }

        public void setViews(Long views) {
            this.views = views;
        }

        public Long getVisitors() {
            return visitors;
        }

        public void setVisitors(Long visitors) {
            this.visitors = visitors;
        }
    }

    /** 按「自然日 + 原始来源页」聚合，供来源趋势使用。 */
    public static class SourceDaily {

        private String day;
        private String source;
        private Long views;

        public String getDay() {
            return day;
        }

        public void setDay(String day) {
            this.day = day;
        }

        public String getSource() {
            return source;
        }

        public void setSource(String source) {
            this.source = source;
        }

        public Long getViews() {
            return views;
        }

        public void setViews(Long views) {
            this.views = views;
        }
    }

    /** 按原始来源页聚合：来源可能为空串，域名归一在服务层完成。 */
    public static class Source {

        private String source;
        private Long views;

        public String getSource() {
            return source;
        }

        public void setSource(String source) {
            this.source = source;
        }

        public Long getViews() {
            return views;
        }

        public void setViews(Long views) {
            this.views = views;
        }
    }
}

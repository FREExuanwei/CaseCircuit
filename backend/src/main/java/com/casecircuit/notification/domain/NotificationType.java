package com.casecircuit.notification.domain;

public enum NotificationType {
    TICKET_SUBMITTED("新工单已提交", "打开工单查看请求详情。"),
    TICKET_ASSIGNED("工单已分派", "打开工单查看当前处理人员。"),
    TICKET_TRANSFERRED("工单已转交", "打开工单查看新的处理人员。"),
    TICKET_STARTED("工单开始处理", "处理人员已开始处理此工单。"),
    TICKET_WAITING("工单正在等待", "打开工单查看当前等待原因。"),
    TICKET_RESUMED("工单恢复处理", "处理人员已恢复处理此工单。"),
    TICKET_RESOLVED("工单已解决", "打开工单查看处理结果。"),
    TICKET_CLOSED("工单已关闭", "打开工单查看结案记录。"),
    TICKET_CANCELLED("工单已取消", "打开工单查看取消记录。"),
    TICKET_REOPENED("工单已重开", "该工单已返回待分派队列。"),
    PUBLIC_COMMENT("工单收到公开回复", "打开工单查看回复。"),
    INTERNAL_COMMENT("工单收到内部备注", "打开工单查看有权访问的备注。"),
    SLA_WARNING("工单临近服务时限", "打开工单查看当前 SLA 计时。"),
    SLA_BREACH("工单服务时限已超时", "打开工单查看 SLA 超时记录。");

    private final String title;
    private final String summary;

    NotificationType(String title, String summary) {
        this.title = title;
        this.summary = summary;
    }

    public String title() { return title; }

    public String summary() { return summary; }
}

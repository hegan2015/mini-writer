package com.miniwriter.agent;

import org.springframework.stereotype.Component;

@Component
public class PhaseGate {

    public enum Phase { REQUIREMENT, OUTLINE, DRAFT, FINAL }

    private volatile Phase current = Phase.REQUIREMENT;

    public Phase current() {
        return current;
    }

    public synchronized void reset() {
        current = Phase.REQUIREMENT;
    }

    /** 允许停留或前进一步；回退/跳步返回错误说明。成功返回 null。 */
    public synchronized String advance(Phase target) {
        int cur = current.ordinal();
        int tgt = target.ordinal();
        if (tgt < cur) {
            return "阶段不能回退：当前已在 " + current + "，不能回到 " + target + "。如需开始新任务，请让用户点击\"新任务\"按钮。";
        }
        if (tgt > cur + 1) {
            return "阶段不能跳步：当前在 " + current + "，下一步只能是 " + Phase.values()[cur + 1] + "。";
        }
        current = target;
        return null;
    }
}
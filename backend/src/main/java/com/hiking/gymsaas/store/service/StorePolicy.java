package com.hiking.gymsaas.store.service;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.store.model.entity.Store;

/** Optional fields preserve the stored values for older clients, including explicit zero grace. */
public record StorePolicy(
        int slotMinutes,
        int entryGraceMinutes,
        int exitGraceMinutes,
        int noShowPenalty,
        int noShowLimit,
        int inactivityMinutes,
        int quietSeconds,
        int lightOffDelaySeconds) {
    public static final StorePolicy DEFAULT = new StorePolicy(60, 5, 0, 10, 3, 15, 15, 5);

    public StorePolicy {
        if (slotMinutes != 15 && slotMinutes != 30 && slotMinutes != 60) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    public interface Input {
        Integer slotMinutes();
        Integer entryGraceMinutes();
        Integer exitGraceMinutes();
        Integer noShowPenalty();
        Integer noShowLimit();
        Integer inactivityMinutes();
        Integer quietSeconds();
        Integer lightOffDelaySeconds();

        default StorePolicy resolve(Store store) {
            StorePolicy base = store == null ? DEFAULT : of(store);
            return new StorePolicy(
                    slotMinutes() == null ? base.slotMinutes : slotMinutes(),
                    entryGraceMinutes() == null ? base.entryGraceMinutes : entryGraceMinutes(),
                    exitGraceMinutes() == null ? base.exitGraceMinutes : exitGraceMinutes(),
                    noShowPenalty() == null ? base.noShowPenalty : noShowPenalty(),
                    noShowLimit() == null ? base.noShowLimit : noShowLimit(),
                    inactivityMinutes() == null ? base.inactivityMinutes : inactivityMinutes(),
                    quietSeconds() == null ? base.quietSeconds : quietSeconds(),
                    lightOffDelaySeconds() == null ? base.lightOffDelaySeconds : lightOffDelaySeconds());
        }
    }

    public static StorePolicy of(Store store) {
        return new StorePolicy(
                store.getSlotMinutes() == null ? DEFAULT.slotMinutes : store.getSlotMinutes(),
                store.getEntryGraceMinutes() == null ? DEFAULT.entryGraceMinutes : store.getEntryGraceMinutes(),
                store.getExitGraceMinutes() == null ? DEFAULT.exitGraceMinutes : store.getExitGraceMinutes(),
                store.getNoShowPenalty() == null ? DEFAULT.noShowPenalty : store.getNoShowPenalty(),
                store.getNoShowLimit() == null ? DEFAULT.noShowLimit : store.getNoShowLimit(),
                store.getInactivityMinutes() == null ? DEFAULT.inactivityMinutes : store.getInactivityMinutes(),
                store.getQuietSeconds() == null ? DEFAULT.quietSeconds : store.getQuietSeconds(),
                store.getLightOffDelaySeconds() == null ? DEFAULT.lightOffDelaySeconds : store.getLightOffDelaySeconds());
    }

    public void populate(Store store) {
        store.setSlotMinutes(slotMinutes);
        store.setEntryGraceMinutes(entryGraceMinutes);
        store.setExitGraceMinutes(exitGraceMinutes);
        store.setNoShowPenalty(noShowPenalty);
        store.setNoShowLimit(noShowLimit);
        store.setInactivityMinutes(inactivityMinutes);
        store.setQuietSeconds(quietSeconds);
        store.setLightOffDelaySeconds(lightOffDelaySeconds);
    }
}

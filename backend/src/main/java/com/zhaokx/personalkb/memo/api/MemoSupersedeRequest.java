package com.zhaokx.personalkb.memo.api;

import java.util.UUID;

/**
 * 17.4.2 取代的入参：byMemoId 必填，是取代 {id} 那条的新备忘编号。
 */
public record MemoSupersedeRequest(
        UUID byMemoId) {
}

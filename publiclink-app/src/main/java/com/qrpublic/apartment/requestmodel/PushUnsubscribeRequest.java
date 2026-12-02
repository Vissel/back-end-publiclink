package com.qrpublic.apartment.requestmodel;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Which browser registration to forget. The endpoint is the whole identity of a
 * subscription, so nothing else is needed - and nothing else is accepted, which
 * keeps this from being usable to enumerate or drop somebody else's row.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PushUnsubscribeRequest {

    private String endpoint;
}

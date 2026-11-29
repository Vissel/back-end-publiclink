package com.qrpublic.apartment.news.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The fresh share tally after one counted share click. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ShareCountDTO {
    private int shareCount;
}

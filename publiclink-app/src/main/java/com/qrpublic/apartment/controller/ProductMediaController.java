package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.constant.HeaderConstant;
import com.qrpublic.apartment.entity.ProductMediaAsset;
import com.qrpublic.apartment.product.ProductMediaAssetDomain;
import com.qrpublic.apartment.product.ProductMediaPolicy;
import com.qrpublic.apartment.product.ProductMediaUploadAccumulator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Uploads of product images and videos, which is how media stops being a
 * base64 string inside a JSON product payload.
 * <p>
 * The endpoint is authenticated rather than public: the gateway's permit-all
 * list covers {@code /api/v1/publish/**} only, so this path arrives with a
 * validated JWT and a trustworthy {@code X-User-ID}. That identity plus the
 * {@code requestUuid} is what the uploaded file is stamped with, and it is the
 * only reason a later save can prove the file belongs to this seller.
 * <p>
 * One file per call, by design. The gallery uploads in parallel, and a
 * single-file request is what lets the size cap abort the stream at the first
 * byte past the limit; a multi-file body would have to be fully buffered to
 * know
 * the total.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/product-media")
public class ProductMediaController {

    @Autowired
    private ProductMediaPolicy policy;

    @Autowired
    private ProductMediaAssetDomain assetDomain;

    /**
     * Stores one file and returns the reference the product save must echo
     * back. The response carries the public {@code url} as well so a caller can
     * preview what it just uploaded without a round trip through the save.
     */
    @PostMapping(value = "/uploads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ResponseEntity<Map<String, Object>>> upload(
            @RequestParam("requestUuid") String requestUuid,
            @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String caller,
            @RequestBody Flux<PartEvent> parts) {
        return ProductMediaUploadAccumulator.collectOneFile(parts, policy)
                .flatMap(upload -> Mono.fromCallable(() -> assetDomain.store(upload, requestUuid, caller))
                        .subscribeOn(Schedulers.boundedElastic()))
                .map(asset -> ResponseEntity.ok(toBody(asset)));
    }

    private static Map<String, Object> toBody(ProductMediaAsset asset) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("assetId", asset.getUuid());
        body.put("mediaType", asset.getMediaType());
        body.put("mimeType", asset.getMimeType());
        body.put("sizeBytes", asset.getSizeBytes());
        body.put("url", ProductMediaAssetDomain.urlFor(asset.getUuid()));
        return body;
    }
}

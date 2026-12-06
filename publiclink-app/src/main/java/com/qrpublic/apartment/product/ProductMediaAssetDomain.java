package com.qrpublic.apartment.product;

import com.qrpublic.apartment.entity.Picture;
import com.qrpublic.apartment.entity.ProductMediaAsset;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.repository.ProductMediaAssetRepository;
import com.qrpublic.apartment.repository.RequestRepository;
import com.qrpublic.apartment.requestmodel.PictureDTO;
import com.qrpublic.apartment.service.CallerRoleService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The rules around a product media file that lives on disk instead of in
 * {@code picture.data}: who may upload one, when it becomes part of a product,
 * and what may be read back.
 * <p>
 * It is deliberately the only class that knows both halves. A
 * {@link ProductMediaStore} write without the matching metadata row (or the
 * reverse) is exactly the "file exists but nothing can serve it" state this
 * design has to avoid, so the pair is always created here, and the two write
 * paths (create and edit) bind references through {@link #bindForRequest}
 * rather than touching the repository directly.
 * <p>
 * Every method blocks on JPA and the filesystem and is therefore called from
 * {@code Mono.fromCallable(...).subscribeOn(Schedulers.boundedElastic())}.
 */
@Slf4j
@Component
public class ProductMediaAssetDomain {

    /**
     * Public read path of a stored file, as handed to the frontend. Context
     * first, matching {@code /comment/...} and {@code /news/...}: the client
     * joins it onto the gateway base. It sits under {@code /api/v1/publish/}
     * because an {@code <img src>} cannot send an Authorization header, and the
     * gateway permits that prefix. The asset uuid in the last segment is
     * unguessable, which is what keeps the endpoint from leaking files a product
     * never adopted.
     */
    public static final String CONTENT_PATH = "/publiclink/api/v1/publish/product-media/";

    @Autowired
    private ProductMediaPolicy policy;

    @Autowired
    private ProductMediaStore store;

    @Autowired
    private ProductMediaAssetRepository assetRepository;

    @Autowired
    private RequestRepository requestRepository;

    @Autowired
    private CallerRoleService callerRoleService;

    /**
     * Stores one uploaded file against a request and returns its metadata row.
     * The bytes are classified from their signature before anything is written,
     * so a renamed binary never becomes a servable asset.
     */
    public ProductMediaAsset store(ProductMediaUploadAccumulator.Upload upload, String requestUuid, String caller) {
        requireRequestOwnership(requestUuid, caller);
        ProductMediaPolicy.MediaKind kind = policy.classify(
                headOf(upload.bytes()), upload.fileName(), upload.contentType());
        policy.requireSize(kind.mediaType(), upload.bytes().length);

        ProductMediaStore.Stored stored = store.write(upload.bytes(), kind.extension());
        ProductMediaAsset asset = new ProductMediaAsset();
        asset.setUuid(UUID.randomUUID().toString());
        asset.setRequestUuid(requestUuid.trim());
        asset.setOwnerUsername(blank(caller) ? null : caller.trim());
        asset.setStorageKey(stored.storageKey());
        asset.setMediaType(kind.mediaType());
        asset.setMimeType(kind.mimeType());
        asset.setSizeBytes(upload.bytes().length);
        asset.setSha256(stored.sha256());
        asset.setState(ProductMediaAsset.STATE_READY);
        asset.setCreatedAt(new Timestamp(System.currentTimeMillis()));
        ProductMediaAsset saved = assetRepository.save(asset);
        log.info("Stored product media asset {} ({}, {} bytes) for request {}",
                saved.getUuid(), saved.getMimeType(), saved.getSizeBytes(), requestUuid);
        return saved;
    }

    /**
     * Attaches already-uploaded assets to the products of a request, as part of
     * a create or edit transaction.
     * <p>
     * An asset may only be attached to the request it was uploaded against:
     * that single rule is what stops a caller from mounting somebody else's
     * upload by guessing or replaying a uuid. Re-attaching an asset that is
     * already {@code BOUND} to the same request is normal and idempotent - the
     * edit dialog resends unchanged media - and one file may legitimately back
     * several pictures, so nothing here enforces single use.
     *
     * @param assetIds       referenced assets, in gallery order
     * @param request        the request the product belongs to
     * @param inlineCount    attachments arriving as inline base64 in the same call,
     *                       counted against the per-product limit
     * @param inlineHasVideo whether one of those inline attachments is a video
     * @return the assets by uuid, for the caller to stamp onto {@code Picture}
     */
    public Map<String, ProductMediaAsset> bindForRequest(Collection<String> assetIds, Request request,
            int inlineCount, boolean inlineHasVideo) {
        Map<String, ProductMediaAsset> resolved = validateReferences(assetIds, request, inlineCount, inlineHasVideo);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        List<ProductMediaAsset> toSave = new ArrayList<>();
        for (ProductMediaAsset asset : resolved.values()) {
            if (ProductMediaAsset.STATE_READY.equals(asset.getState())) {
                asset.setState(ProductMediaAsset.STATE_BOUND);
                asset.setBoundAt(now);
                toSave.add(asset);
            }
        }
        if (!toSave.isEmpty()) {
            assetRepository.saveAll(toSave);
        }
        return resolved;
    }

    /**
     * The read-only half of {@link #bindForRequest}: does every reference exist,
     * belong to this request, and keep the combined attachment rules intact?
     * <p>
     * Called BEFORE a plan slot is consumed, so a stale or foreign reference
     * cannot cost a seller an environment. Limit breaches are
     * {@link IllegalArgumentException}, matching what
     * {@link ProductMediaValidator} throws for inline attachments; identity and
     * availability problems are {@link ApplicationException} with their own
     * status.
     */
    public Map<String, ProductMediaAsset> validateReferences(Collection<String> assetIds, Request request,
            int inlineCount, boolean inlineHasVideo) {
        if (assetIds == null || assetIds.isEmpty()) {
            return Map.of();
        }
        List<String> ids = new ArrayList<>(assetIds.size());
        for (String id : assetIds) {
            if (blank(id)) {
                throw new IllegalArgumentException("An attachment reference is missing.");
            }
            if (!ids.contains(id.trim())) {
                ids.add(id.trim());
            }
        }
        if (inlineCount + ids.size() > policy.getMaxAttachments()) {
            throw new IllegalArgumentException(
                    "A product can have at most " + policy.getMaxAttachments() + " attachments in total.");
        }

        Map<String, ProductMediaAsset> found = new LinkedHashMap<>();
        for (ProductMediaAsset asset : assetRepository.findByUuidIn(ids)) {
            found.put(asset.getUuid(), asset);
        }
        int videoCount = inlineHasVideo ? 1 : 0;
        for (String id : ids) {
            ProductMediaAsset asset = found.get(id);
            if (asset == null) {
                throw new ApplicationException("Uploaded media not found: " + id, 404);
            }
            if (request == null || asset.getRequestUuid() == null
                    || !asset.getRequestUuid().equals(request.getReqUUID())) {
                throw new ApplicationException("This uploaded file belongs to a different sale environment.", 403);
            }
            if (ProductMediaValidator.VIDEO.equals(asset.getMediaType()) && ++videoCount > 1) {
                throw new IllegalArgumentException("A product can have at most 1 video attachment.");
            }
            if (!store.exists(asset.getStorageKey())) {
                throw new ApplicationException(
                        "The uploaded file is no longer available. Please upload it again.", 409);
            }
        }
        return found;
    }

    /**
     * Turns one gallery payload - a mix of uploaded references and legacy inline
     * base64 - into the pictures a product should hold, in the order given.
     * <p>
     * Both write paths (create and edit) go through here so the attachment
     * limits are enforced once, over the COMBINED list: counting only what
     * {@link ProductMediaValidator} sees would let six inline images plus six
     * references through, and validating the inline half alone would let a second
     * video in through the disk half.
     */
    public List<PictureDraft> toPictureDrafts(List<PictureSpec> specs, Request request) {
        return resolve(specs, request, true);
    }

    /**
     * Same rules, no writes: used to reject a bad gallery before a plan slot is
     * consumed, when the assets must not be marked bound yet.
     */
    public void validateOnly(List<PictureSpec> specs, Request request) {
        resolve(specs, request, false);
    }

    private List<PictureDraft> resolve(List<PictureSpec> specs, Request request, boolean bind) {
        if (specs == null || specs.isEmpty()) {
            return List.of();
        }
        List<String> inlineData = new ArrayList<>();
        List<String> inlineTypes = new ArrayList<>();
        List<String> references = new ArrayList<>();
        for (PictureSpec spec : specs) {
            if (!blank(spec.attachmentId())) {
                references.add(spec.attachmentId());
            } else {
                inlineData.add(spec.data());
                inlineTypes.add(spec.mediaType());
            }
        }
        List<ProductMediaValidator.NormalizedMedia> inline = ProductMediaValidator.validate(inlineData, inlineTypes);
        boolean inlineHasVideo = inline.stream()
                .anyMatch(media -> ProductMediaValidator.VIDEO.equals(media.mediaType()));
        Map<String, ProductMediaAsset> bound = bind
                ? bindForRequest(references, request, inline.size(), inlineHasVideo)
                : validateReferences(references, request, inline.size(), inlineHasVideo);

        List<PictureDraft> drafts = new ArrayList<>(specs.size());
        int inlineIndex = 0;
        for (PictureSpec spec : specs) {
            if (!blank(spec.attachmentId())) {
                ProductMediaAsset asset = bound.get(spec.attachmentId().trim());
                drafts.add(new PictureDraft(spec.title(), null, asset.getMediaType(), asset.getUuid()));
            } else {
                ProductMediaValidator.NormalizedMedia media = inline.get(inlineIndex++);
                drafts.add(new PictureDraft(spec.title(), media.data(), media.mediaType(), null));
            }
        }
        return drafts;
    }

    /**
     * What the download endpoint serves: the metadata row plus the file it
     * points at. An asset no product ever adopted answers 404 even when its
     * uuid is known, so an abandoned upload does not become a public file host.
     */
    public Download resolveForDownload(String assetUuid) {
        if (blank(assetUuid)) {
            throw new ApplicationException("Media file not found.", 404);
        }
        ProductMediaAsset asset = assetRepository.findById(assetUuid.trim())
                .orElseThrow(() -> new ApplicationException("Media file not found.", 404));
        if (!ProductMediaAsset.STATE_BOUND.equals(asset.getState())) {
            throw new ApplicationException("Media file not found.", 404);
        }
        return new Download(asset, store.resolveForRead(asset.getStorageKey()));
    }

    /** Public read URL of one asset, as returned inside {@code PictureDTO.url}. */
    public static String urlFor(String assetUuid) {
        return blank(assetUuid) ? null : CONTENT_PATH + assetUuid.trim();
    }

    /**
     * A stored {@code Picture} as the client sees it: the public URL whenever the
     * bytes moved to disk, and the inline base64 only while they have not.
     * <p>
     * Both halves are carried during the migration window because a reader
     * cannot know which rows were backfilled, and a picture that lost its file
     * must still render from what the row holds. Every read path maps pictures
     * through here so the rule exists once.
     */
    public static PictureDTO toDTO(Picture picture) {
        PictureDTO dto = new PictureDTO(picture.getLink(), picture.getTitle(), picture.getData(),
                picture.getMediaType());
        dto.setAttachmentId(picture.getAssetId());
        dto.setUrl(urlFor(picture.getAssetId()));
        return dto;
    }

    private void requireRequestOwnership(String requestUuid, String caller) {
        if (blank(requestUuid)) {
            throw new ApplicationException("requestUuid is required.", 400);
        }
        if (blank(caller)) {
            throw new ApplicationException("Sign in to upload product media.", 401);
        }
        // Unlocked read on purpose: the upload runs on the request thread with no
        // transaction, and findByReqUUID's PESSIMISTIC_READ lock is refused there
        // ("Query requires transaction be in progress"), which was the upload 500.
        // Nothing here mutates the row, so the lock bought nothing.
        Request request = requestRepository.findByReqUUID(requestUuid.trim())
                .orElseThrow(() -> new ApplicationException("Request not found: " + requestUuid, 404));
        String username = caller.trim();
        boolean owner = username.equals(request.getSellerName())
                || username.equals(request.resolveCreatorName());
        if (!owner && !callerRoleService.isAdmin(username)) {
            throw new ApplicationException("You can only upload media for your own sale environment.", 403);
        }
    }

    private static byte[] headOf(byte[] bytes) {
        int length = Math.min(bytes.length, ProductMediaPolicy.SNIFF_BYTES);
        byte[] head = new byte[length];
        System.arraycopy(bytes, 0, head, 0, length);
        return head;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** Metadata row plus the resolved file to stream. */
    public record Download(ProductMediaAsset asset, Path file) {
    }

    /** One requested gallery item, as it arrived: a reference or inline bytes. */
    public record PictureSpec(String title, String data, String mediaType, String attachmentId) {
    }

    /**
     * A validated item ready to become a {@code Picture} row: exactly one of
     * {@code data} (legacy inline) and {@code assetId} (stored on disk) is set.
     */
    public record PictureDraft(String title, String data, String mediaType, String assetId) {
    }
}

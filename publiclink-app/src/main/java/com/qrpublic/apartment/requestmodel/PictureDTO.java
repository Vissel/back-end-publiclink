package com.qrpublic.apartment.requestmodel;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PictureDTO {
	private String link;

	private String title;

	private String data;

	/** IMAGE or VIDEO. */
	private String mediaType;

	/**
	 * uuid of the {@code product_media_asset} holding the bytes, when the media
	 * lives on disk instead of inline. The edit dialog sends it back unchanged so
	 * an untouched picture is re-attached rather than re-uploaded.
	 */
	private String attachmentId;

	/**
	 * Public read path of the stored file ({@code /publiclink/api/v1/publish/
	 * product-media/{uuid}}), null for a picture whose bytes are still inline.
	 * The frontend joins it onto the gateway base, like the comment and news
	 * download URLs do, and uses it first: a URL costs the page nothing to
	 * carry, while {@link #data} is a base64 blob inside every product JSON.
	 */
	private String url;

	public PictureDTO(String link, String title, String data) {
		this(link, title, data, "IMAGE", null, null);
	}

	public PictureDTO(String link, String title, String data, String mediaType) {
		this(link, title, data, mediaType, null, null);
	}
}

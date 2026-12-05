package com.qrpublic.apartment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "picture")
@Getter
@Setter
@NoArgsConstructor
public class Picture {
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long picId;

	private String link;

	private String title;

	@Column(columnDefinition = "LONGTEXT")
	private String data;

	/** IMAGE or VIDEO; legacy rows default to IMAGE. */
	@Column(name = "media_type", nullable = false, length = 10)
	private String mediaType = "IMAGE";

	/**
	 * uuid of the {@link ProductMediaAsset} whose disk file holds these bytes
	 * (changeset 049). Deliberately a plain column rather than an association:
	 * a picture is loaded by far too many read paths to drag a media metadata
	 * row (and with it an extra select) along everywhere, and product removal
	 * must never cascade into media lifecycle, which another service owns.
	 * <p>
	 * Null means "no asset" - every row written before this release, whose bytes
	 * are still inline in {@link #data}. Both may be set during the migration
	 * window, in which case the asset is authoritative and {@code data} is the
	 * legacy copy kept for rollback.
	 */
	@Column(name = "asset_id", length = 36)
	private String assetId;

	public Picture(String l, String t) {
		this.link = l;
		this.title = t;
	}
}

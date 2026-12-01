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

	public PictureDTO(String link, String title, String data) {
		this(link, title, data, "IMAGE");
	}
}

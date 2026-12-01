-- Standard product description and explicit image/video attachment metadata.
-- Existing pictures remain images and remain readable without a client change.
ALTER TABLE product ADD COLUMN description TEXT NULL;
ALTER TABLE picture ADD COLUMN media_type VARCHAR(10) NOT NULL DEFAULT 'IMAGE';

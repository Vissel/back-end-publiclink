package com.qrpublic.apartment.service;

import com.qrpublic.apartment.core.model.RequestModel;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.entity.User;
import com.qrpublic.apartment.model.PriceModel;
import com.qrpublic.apartment.model.SellerDTO;
import com.qrpublic.apartment.requestmodel.RequestDTO;
import com.qrpublic.apartment.saleenv.request.CreateRequestIdRequest;
import com.qrpublic.apartment.saleenv.response.CreateRequestIdResponse;
import reactor.core.publisher.Mono;

public interface RequestService {
    public RequestDTO createTempRequestDTO(SellerDTO seller);

    public String generatePublicLink(SellerDTO requestDTO);

    public String generateSellerAuthLink(User seller, long reqId);

    public Request saveRequest(Request request);

    public RequestModel saveRequest(RequestDTO requestDTO, PriceModel priceModel);

    public Request saveAuthenticatedRequest(long requestId);

    /**
     * @param createdByUsername the authenticated caller from the gateway-forwarded
     *                          X-User-ID header, recorded on the request as its
     *                          creator. Never taken from the request body.
     */
    Mono<CreateRequestIdResponse> generateRequestId(CreateRequestIdRequest request, String createdByUsername);

}

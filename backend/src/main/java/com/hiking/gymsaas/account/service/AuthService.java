package com.hiking.gymsaas.account.service;

import com.hiking.gymsaas.account.model.dto.AuthRequests;
import com.hiking.gymsaas.account.model.vo.AuthViews;

public interface AuthService {
    AuthViews.AdminToken adminLogin(AuthRequests.AdminLogin request, String clientAddress);
    AuthViews.CustomerToken wechatLogin(AuthRequests.WechatLogin request, String clientAddress);
    AuthViews.CustomerToken devLogin(AuthRequests.DevLogin request, String key, String clientAddress);
    AuthViews.Admin adminMe();
    AuthViews.MyProfile customerMe();
    AuthViews.MyProfile updateProfile(String key, AuthRequests.ProfileUpdate request);
    AuthViews.CustomerProfile renameCustomer(String key, AuthRequests.Nickname request);
    AuthViews.BindingChallenge issueBindingCode(AuthRequests.BindingNumber request);
    AuthViews.CustomerProfile bindPhone(String key, AuthRequests.PhoneBinding request);
    AuthViews.CustomerProfile unbindPhone(String key);
    AuthViews.PhoneChallenge phoneChallenge(AuthRequests.PhoneChallenge request, String key,
                                             String clientAddress);
    AuthViews.CustomerToken phoneLogin(AuthRequests.PhoneLogin request, String key);
    void changePassword(AuthRequests.ChangePassword request);
    void logout();
}

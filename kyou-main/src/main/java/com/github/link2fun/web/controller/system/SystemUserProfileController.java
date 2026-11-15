package com.github.link2fun.web.controller.system;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.github.link2fun.support.annotation.Log;
import com.github.link2fun.support.context.action.ActionContext;
import com.github.link2fun.support.core.domain.Resp;
import com.github.link2fun.support.core.domain.dto.SysUserDTO;
import com.github.link2fun.support.core.domain.model.SessionUser;
import com.github.link2fun.support.enums.BusinessType;
import com.github.link2fun.system.modular.user.model.req.SysUserProfileModifyReq;
import com.github.link2fun.system.modular.user.service.ISystemUserService;
import com.github.link2fun.web.model.vo.AvatarResponse;
import com.github.link2fun.web.model.vo.UserProfileResponse;
import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.MethodType;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.Validated;

/**
 * 个人信息 业务处理
 *
 * @author ruoyi
 */
@Controller
@Mapping("/system/user/profile")
public class SystemUserProfileController {


  @Inject
  private ISystemUserService userService;

  /**
   * 个人信息
   */
  @SaCheckLogin
  @Mapping(method = MethodType.GET)
  public UserProfileResponse profile() {
    SessionUser currentUser = ActionContext.current().getCurrentUserNotNull();
    SysUserDTO user = currentUser.getUser();
    UserProfileResponse response = new UserProfileResponse();
    response.setData(user);
    response.setRoleGroup(userService.joinRoleNamesByUserName(currentUser.getUsername()));
    response.setPostGroup(userService.joinPostNamesByUserName(currentUser.getUsername()));
    return response;
  }

  /**
   * 修改用户
   */
  @SaCheckLogin
  @Log(title = "个人信息", businessType = BusinessType.UPDATE, mask = true)
  @Mapping(method = MethodType.PUT)
  public Resp<Void> updateProfile(@Validated @Body SysUserProfileModifyReq modifyReq) {
    final Long userId = ActionContext.current().getUserId();
    return Resp.ofAffected(userService.updateMyProfile(userId, modifyReq));
  }

  /**
   * 修改密码
   */
  @SaCheckLogin
  @Log(title = "个人信息", businessType = BusinessType.UPDATE, mask = true)
  @Mapping(value = "/updatePwd", method = MethodType.PUT)
  public Resp<Void> updatePwd(String oldPassword, String newPassword) {
    SessionUser currentUser = ActionContext.current().getCurrentUserNotNull();
    userService.updateMyPassword(currentUser.getUserId(), currentUser.getUsername(), oldPassword, newPassword);
    return Resp.success();
  }

  /**
   * 头像上传
   */
  @SaCheckLogin
  @Log(title = "用户头像", businessType = BusinessType.UPDATE)
  @Mapping(value = "/avatar", method = MethodType.POST)
  public AvatarResponse avatar(@Param("avatarfile") UploadedFile file) throws Exception {
    SessionUser currentUser = ActionContext.current().getCurrentUserNotNull();
    final String avatar = userService.updateMyAvatarFile(currentUser.getUserId(), currentUser.getUsername(), file);
    AvatarResponse response = new AvatarResponse();
    response.setImgUrl(avatar);
    return response;
  }
}

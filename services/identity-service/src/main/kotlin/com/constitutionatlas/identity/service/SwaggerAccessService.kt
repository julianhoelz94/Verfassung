package com.constitutionatlas.identity.service

import com.constitutionatlas.identity.BadRequestException
import com.constitutionatlas.identity.api.SwaggerAccessDto
import com.constitutionatlas.identity.api.UpdateSwaggerAccessRequest
import com.constitutionatlas.identity.repo.SwaggerAccessRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class SwaggerAccessService(
    private val repository: SwaggerAccessRepository,
    private val authService: AuthService,
) {
    /** Returns the current public API documentation switch for the gateway's access check. */
    fun publicPolicy(): SwaggerAccessDto = SwaggerAccessDto(repository.enabled())

    /** Returns the deployment's documentation policy to an administrator. */
    fun read(authorization: String?): SwaggerAccessDto {
        authService.requireAdminSession(authorization)
        return publicPolicy()
    }

    /**
     * Requires a freshly verified administrator and an explicit enabled value, then saves and returns the
     * documentation policy.
     */
    @Transactional
    fun update(authorization: String?, request: UpdateSwaggerAccessRequest): SwaggerAccessDto {
        authService.requireAdminSession(authorization)
        authService.requireFreshStepUp(authorization)
        repository.update(request.enabled ?: throw BadRequestException("enabled is required"))
        return publicPolicy()
    }
}

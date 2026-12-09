@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package dev.velum.core.security

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSArray
import platform.Foundation.NSData
import platform.Foundation.NSDictionary
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitAll
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnAttributes
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.darwin.OSStatus

/**
 * iOS Keychain-backed [SecureStore] (#35, closes iOS S15).
 * Stores values as generic passwords scoped to [service] with
 * `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` (device-local, no iCloud Keychain sync).
 */
class IosSecureStore(
    private val service: String = "dev.velum.securestore",
) : SecureStore {

    override suspend fun putString(key: String, value: String) = withContext(Dispatchers.IO) {
        val data = (value as NSString).dataUsingEncoding(NSUTF8StringEncoding)
            ?: throw SecureStoreUnavailableException(IllegalStateException("UTF-8 encoding failed"))
        val query = baseQuery(key)
        val update = createDict().apply {
            add(kSecValueData, data)
            CFDictionaryAddValue(this, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        }
        try {
            val status = SecItemUpdate(query, update)
            if (status == errSecItemNotFound) {
                val addDict = baseQuery(key).apply {
                    add(kSecValueData, data)
                    CFDictionaryAddValue(this, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                }
                try {
                    val addStatus = SecItemAdd(addDict, null)
                    checkStatus(addStatus, "put")
                } finally {
                    CFRelease(addDict)
                }
            } else {
                checkStatus(status, "update")
            }
        } finally {
            CFRelease(query)
            CFRelease(update)
        }
    }

    override suspend fun getString(key: String): String? = withContext(Dispatchers.IO) {
        memScoped {
            val query = baseQuery(key).apply {
                CFDictionaryAddValue(this, kSecReturnData, kCFBooleanTrue)
                CFDictionaryAddValue(this, kSecMatchLimit, kSecMatchLimitOne)
            }
            val resultRef = alloc<CFTypeRefVar>()
            try {
                val status = SecItemCopyMatching(query, resultRef.ptr)
                if (status == errSecItemNotFound) return@withContext null
                checkStatus(status, "get")
                val obj = CFBridgingRelease(resultRef.value) as? NSData ?: return@withContext null
                NSString.create(obj, NSUTF8StringEncoding)?.toString()
            } finally {
                CFRelease(query)
            }
        }
    }

    override suspend fun remove(key: String) = withContext(Dispatchers.IO) {
        val query = baseQuery(key)
        try {
            val status = SecItemDelete(query)
            if (status != errSecItemNotFound) checkStatus(status, "remove")
        } finally {
            CFRelease(query)
        }
    }

    override suspend fun removeWithPrefix(prefix: String) = withContext(Dispatchers.IO) {
        val accounts = listAccounts().filter { it.startsWith(prefix) }
        for (account in accounts) {
            remove(account)
        }
    }

    override suspend fun contains(key: String): Boolean = withContext(Dispatchers.IO) {
        val query = baseQuery(key).apply {
            CFDictionaryAddValue(this, kSecMatchLimit, kSecMatchLimitOne)
        }
        try {
            val status = SecItemCopyMatching(query, null)
            when (status) {
                errSecSuccess -> true
                errSecItemNotFound -> false
                else -> throw SecureStoreUnavailableException(
                    IllegalStateException("Keychain contains failed with status $status"),
                )
            }
        } finally {
            CFRelease(query)
        }
    }

    private fun listAccounts(): List<String> = memScoped {
        val query = createDict().apply {
            CFDictionaryAddValue(this, kSecClass, kSecClassGenericPassword)
            add(kSecAttrService, service)
            CFDictionaryAddValue(this, kSecReturnAttributes, kCFBooleanTrue)
            CFDictionaryAddValue(this, kSecMatchLimit, kSecMatchLimitAll)
        }
        val resultRef = alloc<CFTypeRefVar>()
        try {
            val status = SecItemCopyMatching(query, resultRef.ptr)
            if (status == errSecItemNotFound) return emptyList()
            checkStatus(status, "list")
            val array = CFBridgingRelease(resultRef.value) as? NSArray ?: return emptyList()
            val accountKey = CFBridgingRelease(CFRetain(kSecAttrAccount)) ?: return emptyList()
            buildList {
                val count = array.count.toInt()
                for (i in 0 until count) {
                    val item = array.objectAtIndex(i.toULong()) as? NSDictionary ?: continue
                    val acct = item.objectForKey(accountKey) as? String ?: continue
                    add(acct)
                }
            }
        } finally {
            CFRelease(query)
        }
    }

    private fun baseQuery(key: String): CFMutableDictionaryRef = createDict().apply {
        CFDictionaryAddValue(this, kSecClass, kSecClassGenericPassword)
        add(kSecAttrService, service)
        add(kSecAttrAccount, key)
    }

    private fun createDict(): CFMutableDictionaryRef = CFDictionaryCreateMutable(
        kCFAllocatorDefault,
        0,
        kCFTypeDictionaryKeyCallBacks.ptr,
        kCFTypeDictionaryValueCallBacks.ptr,
    ) ?: throw SecureStoreUnavailableException(IllegalStateException("CFDictionaryCreateMutable returned null"))

    private fun CFMutableDictionaryRef.add(key: CFTypeRef?, value: Any) {
        val retained = CFBridgingRetain(value)
        try {
            CFDictionaryAddValue(this, key, retained)
        } finally {
            if (retained != null) CFRelease(retained)
        }
    }

    private fun checkStatus(status: OSStatus, op: String) {
        if (status != errSecSuccess) {
            throw SecureStoreUnavailableException(
                IllegalStateException("Keychain $op failed with status $status"),
            )
        }
    }
}

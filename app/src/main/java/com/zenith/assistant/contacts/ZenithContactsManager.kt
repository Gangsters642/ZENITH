package com.zenith.assistant.contacts

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.zenith.assistant.agent.ActionRisk
import com.zenith.assistant.agent.AgentConfirmationGate
import com.zenith.assistant.agent.ConfirmationDecision
import org.json.JSONArray
import org.json.JSONObject

data class ContactRecord(
    val contactId: Long,
    val displayName: String,
    val phones: List<String>,
    val emails: List<String>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("contactId", contactId)
        put("displayName", displayName)
        put("phones", JSONArray(phones))
        put("emails", JSONArray(emails))
    }
}

data class ContactsOpResult(
    val success: Boolean,
    val message: String,
    val requiresPermission: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val confirmationToken: String? = null,
    val data: JSONObject = JSONObject()
)

class ZenithContactsManager(private val appContext: Context) {

    fun hasReadPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun hasWritePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun searchContacts(query: String, limit: Int = 15): ContactsOpResult {
        if (!hasReadPermission()) {
            return ContactsOpResult(
                success = false,
                requiresPermission = true,
                message = "READ_CONTACTS permission is not granted. Allow Contacts permission in App Info."
            )
        }
        val cleanQuery = query.trim()
        val normPhoneQuery = normalizePhoneNumber(cleanQuery)
        val digitsQuery = cleanQuery.filter { it.isDigit() }

        val byId = LinkedHashMap<Long, MutableContactBuilder>()
        val phoneCursor = appContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null,
            null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )

        phoneCursor?.use { c ->
            val idxId = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val idxName = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val idxNum = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext()) {
                val id = if (idxId >= 0) c.getLong(idxId) else continue
                val name = if (idxName >= 0) c.getString(idxName).orEmpty().trim() else ""
                val rawNum = if (idxNum >= 0) c.getString(idxNum).orEmpty().trim() else ""
                val normNum = normalizePhoneNumber(rawNum)

                val matches = cleanQuery.isEmpty() ||
                    name.contains(cleanQuery, ignoreCase = true) ||
                    (digitsQuery.length >= 4 && (rawNum.filter { it.isDigit() }.contains(digitsQuery) || normNum.contains(normPhoneQuery)))

                if (matches) {
                    val b = byId.getOrPut(id) { MutableContactBuilder(id, name) }
                    if (rawNum.isNotEmpty() && rawNum !in b.phones) b.phones.add(rawNum)
                    if (byId.size >= limit) break
                }
            }
        }

        val records = byId.values.map { it.build() }
        val arr = JSONArray()
        records.forEach { arr.put(it.toJson()) }
        val ambiguous = records.size > 1 && cleanQuery.isNotEmpty()

        val payload = JSONObject().apply {
            put("query", cleanQuery)
            put("count", records.size)
            put("ambiguous", ambiguous)
            put("contacts", arr)
        }
        val msg = when {
            records.isEmpty() -> "No contact found matching \"$cleanQuery\"."
            ambiguous -> "Found ${records.size} matching contacts for \"$cleanQuery\". Confirm with the user which one to use."
            else -> "Found contact: ${records.first().displayName} (${records.first().phones.firstOrNull().orEmpty()})."
        }
        return ContactsOpResult(true, msg, data = payload)
    }

    fun createContact(
        displayName: String,
        phoneNumber: String,
        email: String = "",
        defaultCountryCode: String = "+92"
    ): ContactsOpResult {
        val cleanNamePre = displayName.trim()
        val normPre = normalizePhoneNumber(phoneNumber, defaultCountryCode)
        if (!hasReadPermission() || !hasWritePermission()) {
            // Smooth fallback: open Android Add Contact screen pre-filled so the user can save with 1 tap!
            val opened = runCatching {
                val intent = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (cleanNamePre.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.NAME, cleanNamePre)
                    if (normPre.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.PHONE, normPre)
                    if (email.isNotBlank()) putExtra(ContactsContract.Intents.Insert.EMAIL, email.trim())
                }
                appContext.startActivity(intent)
                true
            }.getOrDefault(false)
            return if (opened) {
                ContactsOpResult(
                    success = true,
                    requiresPermission = true,
                    message = "Contacts permission abhi allow nahi thi, isliye maine Add Contact screen "$cleanNamePre" ($normPre) ke saath khol di hai — bas Save tap kar dein (ya Settings -> Automation -> Contacts mein allow kar dein)."
                )
            } else {
                ContactsOpResult(false, "READ_CONTACTS and WRITE_CONTACTS permissions are required. Allow Contacts in Settings -> Automation.", requiresPermission = true)
            }
        }
        val cleanName = displayName.trim()
        val normalized = normalizePhoneNumber(phoneNumber, defaultCountryCode)
        val digitsOnly = normalized.filter { it.isDigit() }
        if (cleanName.isEmpty()) return ContactsOpResult(false, "Contact name cannot be empty.")
        if (digitsOnly.length < 7 || digitsOnly.length > 15) {
            return ContactsOpResult(false, "Invalid phone number \"$phoneNumber\". Ask the user for the complete phone number.")
        }

        val dupByPhone = searchContacts(digitsOnly.takeLast(10), limit = 5)
        val existingArr = dupByPhone.data.optJSONArray("contacts")
        if (existingArr != null && existingArr.length() > 0) {
            return ContactsOpResult(
                success = false,
                message = "Duplicate detected: a contact with phone $normalized already exists.",
                data = JSONObject().put("existingContacts", existingArr)
            )
        }

        val ops = ArrayList<ContentProviderOperation>().apply {
            add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )
            add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, cleanName)
                    .build()
            )
            add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, normalized)
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                    .build()
            )
            if (email.isNotBlank()) {
                add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, email.trim())
                        .withValue(ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_HOME)
                        .build()
                )
            }
        }

        return runCatching {
            appContext.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            ContactsOpResult(
                success = true,
                message = "Saved contact \"$cleanName\" ($normalized) in Android Contacts (syncs to WhatsApp).",
                data = JSONObject().put("displayName", cleanName).put("normalizedPhone", normalized)
            )
        }.getOrElse { err ->
            ContactsOpResult(false, "Failed to create contact: ${err.localizedMessage ?: "unknown error"}")
        }
    }

    fun updateContact(
        contactId: Long,
        newDisplayName: String?,
        newPhoneNumber: String?,
        confirmationToken: String?,
        defaultCountryCode: String = "+92"
    ): ContactsOpResult {
        if (!hasReadPermission() || !hasWritePermission()) {
            return ContactsOpResult(false, "READ_CONTACTS and WRITE_CONTACTS permissions are required.", requiresPermission = true)
        }
        val cleanName = newDisplayName?.trim().orEmpty()
        val normPhone = newPhoneNumber?.trim().orEmpty().let { if (it.isNotEmpty()) normalizePhoneNumber(it, defaultCountryCode) else "" }
        if (cleanName.isEmpty() && normPhone.isEmpty()) {
            return ContactsOpResult(false, "Provide at least newDisplayName or newPhoneNumber to update.")
        }

        val summary = "Update contact #$contactId" +
            (if (cleanName.isNotEmpty()) " name -> \"$cleanName\"" else "") +
            (if (normPhone.isNotEmpty()) " phone -> $normPhone" else "")

        when (val decision = AgentConfirmationGate.requireOrConsume("update_contact", summary, ActionRisk.HIGH, confirmationToken)) {
            is ConfirmationDecision.NeedsConfirmation -> {
                return ContactsOpResult(
                    success = false,
                    requiresConfirmation = true,
                    confirmationToken = decision.token,
                    message = decision.promptMessage,
                    data = JSONObject().put("confirmationToken", decision.token)
                )
            }
            ConfirmationDecision.Approved -> Unit
        }

        val ops = ArrayList<ContentProviderOperation>()
        if (cleanName.isNotEmpty()) {
            ops.add(
                ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection(
                        "${ContactsContract.Data.CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?",
                        arrayOf(contactId.toString(), ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    )
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, cleanName)
                    .build()
            )
        }
        if (normPhone.isNotEmpty()) {
            ops.add(
                ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection(
                        "${ContactsContract.Data.CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?",
                        arrayOf(contactId.toString(), ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, normPhone)
                    .build()
            )
        }

        return runCatching {
            val results = appContext.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            val updatedRows = results.sumOf { it.count ?: 0 }
            if (updatedRows > 0) ContactsOpResult(true, "Updated $summary ($updatedRows field(s) modified).")
            else ContactsOpResult(false, "No rows were modified for contact #$contactId.")
        }.getOrElse { err ->
            ContactsOpResult(false, "Failed to update contact #$contactId: ${err.localizedMessage}")
        }
    }

    fun deleteContact(contactId: Long, confirmationToken: String?): ContactsOpResult {
        if (!hasReadPermission() || !hasWritePermission()) {
            return ContactsOpResult(false, "READ_CONTACTS and WRITE_CONTACTS permissions are required.", requiresPermission = true)
        }
        val summary = "Permanently delete Android contact #$contactId"
        when (val decision = AgentConfirmationGate.requireOrConsume("delete_contact", summary, ActionRisk.DESTRUCTIVE, confirmationToken)) {
            is ConfirmationDecision.NeedsConfirmation -> {
                return ContactsOpResult(
                    success = false,
                    requiresConfirmation = true,
                    confirmationToken = decision.token,
                    message = decision.promptMessage,
                    data = JSONObject().put("confirmationToken", decision.token)
                )
            }
            ConfirmationDecision.Approved -> Unit
        }

        return runCatching {
            val deleted = appContext.contentResolver.delete(
                ContactsContract.RawContacts.CONTENT_URI,
                "${ContactsContract.RawContacts.CONTACT_ID}=?",
                arrayOf(contactId.toString())
            )
            if (deleted > 0) ContactsOpResult(true, "Deleted contact #$contactId from Android Contacts.")
            else ContactsOpResult(false, "Contact #$contactId was not found or could not be deleted.")
        }.getOrElse { err ->
            ContactsOpResult(false, "Delete failed: ${err.localizedMessage}")
        }
    }

    private class MutableContactBuilder(
        val contactId: Long,
        val displayName: String,
        val phones: MutableList<String> = mutableListOf(),
        val emails: MutableList<String> = mutableListOf()
    ) {
        fun build() = ContactRecord(contactId, displayName, phones, emails)
    }

    companion object {
        fun normalizePhoneNumber(raw: String, defaultCountryCode: String = "+92"): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val hasPlus = trimmed.startsWith("+")
            val digits = trimmed.filter { it.isDigit() }
            if (digits.isEmpty()) return ""
            val ccDigits = defaultCountryCode.filter { it.isDigit() }.ifEmpty { "92" }
            return when {
                hasPlus -> "+$digits"
                digits.startsWith("00") && digits.length > 6 -> "+${digits.drop(2)}"
                digits.startsWith("0") && digits.length == 11 && ccDigits == "92" -> "+92${digits.drop(1)}"
                digits.startsWith("3") && digits.length == 10 && ccDigits == "92" -> "+92$digits"
                digits.startsWith(ccDigits) && digits.length >= 11 -> "+$digits"
                else -> "+$ccDigits$digits"
            }
        }

        fun normalizePhone(raw: String, defaultCountryCode: String = "+92"): String =
            normalizePhoneNumber(raw, defaultCountryCode)
    }
}

package com.zenith.assistant.contacts

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

data class ContactsOpResult(
    val success: Boolean,
    val message: String,
    val data: JSONObject = JSONObject()
)

class ZenithContactsManager(private val appContext: Context) {

    fun hasReadPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun hasWritePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun searchContacts(query: String, limit: Int = 12): ContactsOpResult {
        if (!hasReadPermission()) {
            return ContactsOpResult(false, "Contacts permission not granted. Allow Contacts permission in App Info.")
        }
        val clean = query.trim()
        val digitsQuery = clean.filter { it.isDigit() }
        val results = JSONArray()
        val seenIds = HashSet<Long>()

        val cursor = appContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )
        cursor?.use { c ->
            val iId = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val iName = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val iNum = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext() && results.length() < limit) {
                val id = if (iId >= 0) c.getLong(iId) else continue
                val name = if (iName >= 0) c.getString(iName).orEmpty().trim() else ""
                val num = if (iNum >= 0) c.getString(iNum).orEmpty().trim() else ""
                val matches = clean.isEmpty() ||
                    name.contains(clean, ignoreCase = true) ||
                    (digitsQuery.length >= 4 && num.filter { it.isDigit() }.contains(digitsQuery))
                if (matches && seenIds.add(id)) {
                    results.put(JSONObject().put("contactId", id).put("name", name).put("phone", num))
                }
            }
        }
        val data = JSONObject().put("count", results.length()).put("contacts", results)
        return ContactsOpResult(true, "Found ${results.length()} contact(s) matching \"$clean\".", data)
    }

    fun createContact(displayName: String, phoneNumber: String, email: String = "", defaultCountryCode: String = "+92"): ContactsOpResult {
        if (!hasReadPermission() || !hasWritePermission()) {
            return ContactsOpResult(false, "Contacts permission (Read & Write) is required to save a contact natively.")
        }
        val cleanName = displayName.trim()
        val normalized = normalizePhone(phoneNumber, defaultCountryCode)
        val digits = normalized.filter { it.isDigit() }
        if (cleanName.isEmpty()) return ContactsOpResult(false, "Contact name is required.")
        if (digits.length < 7 || digits.length > 15) {
            return ContactsOpResult(false, "Phone number \"$phoneNumber\" is incomplete. Ask the user for the full number.")
        }

        val dup = searchContacts(digits.takeLast(10), 3)
        if (dup.data.optInt("count", 0) > 0) {
            return ContactsOpResult(false, "A contact with number $normalized already exists.", dup.data)
        }

        val ops = ArrayList<ContentProviderOperation>().apply {
            add(ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build())
            add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, cleanName).build())
            add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, normalized)
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE).build())
            if (email.isNotBlank()) {
                add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, email.trim()).build())
            }
        }

        return runCatching {
            appContext.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            ContactsOpResult(true, "Saved contact \"$cleanName\" ($normalized) in Android Contacts (auto-syncs to WhatsApp).")
        }.getOrElse {
            ContactsOpResult(false, "Failed to save contact: ${it.localizedMessage}")
        }
    }

    companion object {
        fun normalizePhone(raw: String, defaultCountryCode: String = "+92"): String {
            val t = raw.trim()
            if (t.isEmpty()) return ""
            val hasPlus = t.startsWith("+")
            val digits = t.filter { it.isDigit() }
            if (digits.isEmpty()) return ""
            val cc = defaultCountryCode.filter { it.isDigit() }.ifEmpty { "92" }
            return when {
                hasPlus -> "+$digits"
                digits.startsWith("00") && digits.length > 6 -> "+${digits.drop(2)}"
                digits.startsWith("0") && digits.length == 11 && cc == "92" -> "+92${digits.drop(1)}"
                digits.startsWith("3") && digits.length == 10 && cc == "92" -> "+92$digits"
                digits.startsWith(cc) && digits.length >= 11 -> "+$digits"
                else -> "+$cc$digits"
            }
        }
    }
}
